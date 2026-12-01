package app.resourcehub.platform;

import app.resourcehub.platform.business.logic.instance.MultiTenantMigrationBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuditBusiness;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.TenantMigrationReport;
import app.resourcehub.platform.repository.base.TenantConnectionRouter;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import app.resourcehub.platform.repository.structs.StoredPlatformAuditEntry;
import app.resourcehub.platform.repository.structs.StoredTenantPoolStats;
import app.resourcehub.platform.repository.structs.TenantRouterPolicy;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.io.PrintWriter;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-034 [PRU-01 / ADR-016] — TenantConnectionRouter LRU, minIdle=0 y MultiTenantMigrationBusiness")
class MultiTenantRouterAndMigrationTest {

    private static final Instant T0 = Instant.parse("2026-12-01T12:00:00Z");

    @Test
    @DisplayName("ADR-016: Router mantiene presupuesto global acotado, minIdle=0, TTL y desalojo LRU")
    void shouldEnforceGlobalConnectionBudgetMinIdleZeroAndLruEviction() {
        MutableClock clock = new MutableClock(T0);
        TenantRouterPolicy policy = new TenantRouterPolicy(
            4, 2, 3, Duration.ofMinutes(5), Duration.ofSeconds(10)
        );
        List<FakeManagedPool> createdPools = new ArrayList<>();
        TenantConnectionRouter router = new TenantConnectionRouter(
            policy,
            "jdbc:postgresql://localhost:5432/resourcehub?sslmode=disable",
            "dba_api",
            "pass",
            clock,
            (orgId, url, user, pass, maxPoolSize) -> {
                FakeManagedPool pool = new FakeManagedPool(maxPoolSize);
                createdPools.add(pool);
                return pool;
            }
        );

        UUID org1 = UUID.fromString("01936a00-0001-7000-8000-000000000001");
        UUID org2 = UUID.fromString("01936a00-0001-7000-8000-000000000002");
        UUID org3 = UUID.fromString("01936a00-0001-7000-8000-000000000003");

        DataSource ds1 = router.resolveOrCreateDataSource(org1, "localhost", 5432, "resourcehub_org_alfa_db");
        assertThat(createdPools.get(0).minimumIdle()).isZero();
        clock.advance(Duration.ofSeconds(10));

        router.resolveOrCreateDataSource(org2, "pg-node-2.internal", 5433, "resourcehub_org_beta_db");
        assertThat(router.totalReservedConnections()).isEqualTo(4);
        assertThat(router.activePoolCount()).isEqualTo(2);

        // Touch org1 so org2 becomes the LRU candidate
        clock.advance(Duration.ofSeconds(10));
        DataSource ds1Reused = router.resolveOrCreateDataSource(org1, "localhost", 5432, "resourcehub_org_alfa_db");
        assertThat(ds1Reused).isSameAs(ds1);

        // Opening org3 (needs 2 conns -> exceeds budget 4) must evict LRU (org2) cleanly
        clock.advance(Duration.ofSeconds(10));
        router.resolveOrCreateDataSource(org3, " ", 5432, "resourcehub_org_gamma_db");
        assertThat(router.totalReservedConnections()).isLessThanOrEqualTo(4);
        assertThat(createdPools.get(1).isClosed()).isTrue();
        assertThat(createdPools.get(0).isClosed()).isFalse();

        // Advance past idleTtl -> evictIdleEntries closes remaining pools
        clock.advance(Duration.ofMinutes(6));
        int expired = router.evictIdleEntries();
        assertThat(expired).isEqualTo(2);
        assertThat(router.activePoolCount()).isZero();
        assertThat(router.totalReservedConnections()).isZero();
        router.close();
    }

    @Test
    @DisplayName("Router edge cases: validaciones, maxActivePools, re-apertura pool cerrado y HikariCP factory")
    void shouldHandleRouterGuardsReopenClosedPoolZeroTtlAndDefaultHikariFactory() {
        assertThatThrownBy(() -> new TenantConnectionRouter(null, null, null, null, null, null))
            .isInstanceOf(PlatformRepositoryException.class);

        // Default HikariCP factory path (using local test stub / CI HikariCP) with default Clock
        TenantConnectionRouter hikariRouter = new TenantConnectionRouter(
            new TenantRouterPolicy(4, 2, 1, Duration.ZERO, Duration.ofSeconds(5)),
            null,
            null,
            null,
            null
        );
        UUID orgA = UUID.randomUUID();
        UUID orgB = UUID.randomUUID();
        assertThat(hikariRouter.resolveOrCreateDataSource(orgA, "localhost", 5432, "tenant_a_db")).isNotNull();
        // maxActivePools = 1 forces eviction when orgB enters; idleTtl = 0 skips TTL expiry loop
        assertThat(hikariRouter.resolveOrCreateDataSource(orgB, "db-host", 5432, "tenant_b_db")).isNotNull();
        assertThat(hikariRouter.evictIdleEntries()).isZero();
        assertThat(hikariRouter.evict(null)).isFalse();
        assertThat(hikariRouter.evict(UUID.randomUUID())).isFalse();
        assertThat(hikariRouter.evict(orgB)).isTrue();
        hikariRouter.close();

        // Closed pool externally + close exception safety + impossible budget
        List<FakeManagedPool> fakeList = new ArrayList<>();
        TenantConnectionRouter edgeRouter = new TenantConnectionRouter(
            new TenantRouterPolicy(2, 2, 2, Duration.ofMinutes(5), Duration.ofSeconds(5)),
            "jdbc:postgresql://localhost:5432/resourcehub",
            "u",
            "p",
            Clock.fixed(T0, ZoneOffset.UTC),
            (id, url, u, p, max) -> {
                FakeManagedPool pool = new FakeManagedPool(max);
                pool.throwOnClose = !fakeList.isEmpty();
                fakeList.add(pool);
                return pool;
            }
        );
        edgeRouter.resolveOrCreateDataSource(orgA, null, 5432, "tenant_a_db");
        fakeList.get(0).close(); // externally closed
        edgeRouter.resolveOrCreateDataSource(orgA, "localhost", 5432, "tenant_a_db");
        edgeRouter.resolveOrCreateDataSource(orgB, "localhost", 5432, "tenant_b_db"); // evicts & swallows close error
        edgeRouter.close();

        assertThatThrownBy(() -> edgeRouter.resolveOrCreateDataSource(null, "localhost", 5432, "valid_db"))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> edgeRouter.resolveOrCreateDataSource(orgA, "localhost", 0, "valid_db"))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> edgeRouter.resolveOrCreateDataSource(orgA, "localhost", 70000, "valid_db"))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> edgeRouter.resolveOrCreateDataSource(orgA, "localhost", 5432, null))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> edgeRouter.resolveOrCreateDataSource(orgA, "localhost", 5432, "BAD!"))
            .isInstanceOf(PlatformRepositoryException.class);

        TenantConnectionRouter invalidBudgetRouter = new TenantConnectionRouter(
            new TenantRouterPolicy(1, 1, 1, Duration.ofMinutes(5), Duration.ofSeconds(5)),
            "jdbc:postgresql://localhost:5432",
            "u",
            "p",
            null,
            (id, url, u, p, max) -> new FakeManagedPool(max + 2) // consumes 3 > budget 1
        );
        assertThat(invalidBudgetRouter.resolveOrCreateDataSource(orgA, "localhost", 5432, "tenant_a_db")).isNotNull();
        assertThat(invalidBudgetRouter.totalReservedConnections()).isEqualTo(3);
        invalidBudgetRouter.close();
    }

    @Test
    @DisplayName("MultiTenantMigrationBusiness & TenantConnectionRepository: migra ACTIVE, aisla fallos y guarda repos")
    void shouldMigrateActiveTenantsOutsideStartupAndIsolateFailures() {
        Instant now = T0;
        UUID orgActive1 = UUID.fromString("01936a00-0002-7000-8000-000000000001");
        UUID orgSuspended = UUID.fromString("01936a00-0002-7000-8000-000000000002");
        UUID orgActive2 = UUID.fromString("01936a00-0002-7000-8000-000000000003");

        InMemoryOrgRepo orgRepo = new InMemoryOrgRepo();
        orgRepo.insert(new StoredOrganization(
            orgActive1, "org-a", "Org A", "ACTIVE", "UTC", "localhost", 5432, "resourcehub_org_a_db", "10", now, now, null
        ));
        orgRepo.insert(new StoredOrganization(
            orgSuspended, "org-s", "Org S", "SUSPENDED", "UTC",
            "localhost", 5432, "resourcehub_org_s_db", "10", now, now, null
        ));
        orgRepo.insert(new StoredOrganization(
            orgActive2, "org-b", "Org B", "ACTIVE", "UTC", "localhost", 5432, "resourcehub_org_b_db", "10", now, now, null
        ));

        InMemoryTenantAdminDb adminDb = new InMemoryTenantAdminDb("resourcehub_org_a_db", true);
        InMemoryAuditRepo auditRepo = new InMemoryAuditRepo();
        PlatformAuditBusiness auditBiz = new PlatformAuditBusiness(auditRepo, Clock.fixed(T0, ZoneOffset.UTC));
        MultiTenantMigrationBusiness biz = new MultiTenantMigrationBusiness(
            orgRepo, adminDb, auditBiz, Clock.fixed(T0, ZoneOffset.UTC)
        );

        ActorContext paActor = new ActorContext(
            UUID.randomUUID(), null, ActorType.PLATFORM_ADMIN, "PA", OperationalScope.PLATFORM, null, Set.of()
        );
        TenantMigrationReport report = biz.migrateActiveOrganizations(paActor, "corr-mig-1");

        assertThat(report.totalActive()).isEqualTo(2);
        assertThat(report.migratedCount()).isEqualTo(1);
        assertThat(report.failedCount()).isEqualTo(1);
        assertThat(report.failures()).hasSize(1);
        assertThat(orgRepo.findById(orgActive2).orElseThrow().currentSchemaVersion()).isEqualTo("11");
        assertThat(adminDb.migratedDbs).doesNotContain("resourcehub_org_s_db");

        // All succeed batch with ACT-SYS + null audit/clock coverage
        MultiTenantMigrationBusiness sysBiz = new MultiTenantMigrationBusiness(
            orgRepo, new InMemoryTenantAdminDb(null, false), null, null
        );
        ActorContext sysActor = new ActorContext(
            null, null, ActorType.SYSTEM, "SYS", OperationalScope.SYSTEM, null, Set.of()
        );
        assertThat(sysBiz.migrateActiveOrganizations(sysActor, "corr-sys").failedCount()).isZero();
        var sysAuditBiz = new MultiTenantMigrationBusiness(
            orgRepo, new InMemoryTenantAdminDb(null, false), auditBiz, Clock.fixed(T0, ZoneOffset.UTC)
        );
        assertThat(sysAuditBiz.migrateActiveOrganizations(sysActor, "corr-sys-aud").failedCount()).isZero();

        // Authorization and constructor guards
        assertThatThrownBy(() -> new MultiTenantMigrationBusiness(null, adminDb, auditBiz, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new MultiTenantMigrationBusiness(orgRepo, null, auditBiz, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(catchThrowableOfType(
            () -> biz.migrateActiveOrganizations(null, "c-unauth"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);

        ActorContext tenantUser = new ActorContext(
            UUID.randomUUID(), orgActive1, ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        assertThat(catchThrowableOfType(
            () -> biz.migrateActiveOrganizations(tenantUser, "corr-denied"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        ActorContext nonPaRole = new ActorContext(
            UUID.randomUUID(), null, ActorType.PLATFORM_ADMIN, "AD", OperationalScope.PLATFORM, null, Set.of()
        );
        assertThat(catchThrowableOfType(
            () -> biz.migrateActiveOrganizations(nonPaRole, "corr-bad-pa"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        // TenantConnectionRepository uninitialized & initialized branches
        TenantConnectionRepository emptyConnRepo = new TenantConnectionRepository();
        assertThatThrownBy(() -> emptyConnRepo.openTenantDataSource(orgActive1))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThat(emptyConnRepo.evictTenantPool(orgActive1)).isFalse();
        assertThat(emptyConnRepo.evictIdlePools()).isZero();
        assertThat(emptyConnRepo.listPoolStats()).isEmpty();
        assertThat(emptyConnRepo.reservedConnections()).isZero();
        emptyConnRepo.closeAll();

        TenantConnectionRouter router = new TenantConnectionRouter(
            TenantRouterPolicy.defaults(),
            "jdbc:postgresql://localhost:5432/resourcehub",
            "dba_api",
            "pass",
            Clock.fixed(T0, ZoneOffset.UTC),
            (orgId, url, user, pass, maxPoolSize) -> new FakeManagedPool(maxPoolSize)
        );
        TenantConnectionRepository connRepo = new TenantConnectionRepository(router, orgRepo);
        assertThatThrownBy(() -> connRepo.openTenantDataSource(null))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> connRepo.openTenantDataSource(UUID.randomUUID()))
            .isInstanceOf(PlatformRepositoryException.class);
        assertThatThrownBy(() -> connRepo.openTenantDataSource(orgSuspended))
            .isInstanceOf(PlatformRepositoryException.class);

        assertThat(connRepo.openTenantDataSource(orgActive1)).isNotNull();
        assertThat(connRepo.reservedConnections()).isEqualTo(4);
        assertThat(connRepo.evictIdlePools()).isZero();
        List<StoredTenantPoolStats> stats = connRepo.listPoolStats();
        assertThat(stats).hasSize(1);
        assertThat(connRepo.evictTenantPool(orgActive1)).isTrue();
        connRepo.closeAll();
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advance(Duration d) {
            this.current = this.current.plus(d);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }

    private static final class FakeManagedPool implements TenantConnectionRouter.ManagedPool {

        private final int maxPoolSize;
        private final DataSource ds = new StubDataSource();
        private volatile boolean closed = false;
        private boolean throwOnClose = false;

        private FakeManagedPool(int maxPoolSize) {
            this.maxPoolSize = maxPoolSize;
        }

        @Override public DataSource dataSource() { return ds; }
        @Override public int maxPoolSize() { return maxPoolSize; }
        @Override public int minimumIdle() { return 0; }
        @Override public boolean isClosed() { return closed; }

        @Override
        public void close() {
            closed = true;
            if (throwOnClose) {
                throw new IllegalStateException("Injected close error");
            }
        }
    }

    private static final class StubDataSource implements DataSource {
        @Override public Connection getConnection() throws SQLException { throw new SQLException("stub"); }
        @Override public Connection getConnection(String u, String p) throws SQLException { throw new SQLException("stub"); }
        @Override public PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(PrintWriter out) {}
        @Override public void setLoginTimeout(int s) {}
        @Override public int getLoginTimeout() { return 0; }
        @Override public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }
        @Override public <T> T unwrap(Class<T> i) throws SQLException { throw new SQLException("stub"); }
        @Override public boolean isWrapperFor(Class<?> i) { return false; }
    }

    private static final class InMemoryOrgRepo extends OrganizationRepository {

        private final Map<UUID, StoredOrganization> byId = new LinkedHashMap<>();

        @Override
        public Optional<StoredOrganization> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public List<StoredOrganization> findAll() {
            return List.copyOf(byId.values());
        }

        @Override
        public StoredOrganization insert(StoredOrganization org) {
            byId.put(org.id(), org);
            return org;
        }

        @Override
        public void updateSchemaVersion(UUID id, String version, Instant updatedAt) {
            StoredOrganization cur = byId.get(id);
            byId.put(id, new StoredOrganization(
                cur.id(), cur.slug(), cur.name(), cur.status(), cur.initialTimeZoneId(),
                cur.dbHost(), cur.dbPort(), cur.dbName(), version, cur.createdAt(), updatedAt, cur.archivedAt()
            ));
        }
    }

    private static final class InMemoryTenantAdminDb extends TenantDatabaseAdminRepository {

        private final String failingDb;
        private final boolean nullMessageOnFail;
        private final List<String> migratedDbs = new ArrayList<>();

        private InMemoryTenantAdminDb(String failingDb, boolean nullMessageOnFail) {
            this.failingDb = failingDb;
            this.nullMessageOnFail = nullMessageOnFail;
        }

        @Override
        public String migrateTenantDatabase(String dbName) {
            migratedDbs.add(dbName);
            if (failingDb != null && failingDb.equals(dbName)) {
                if (nullMessageOnFail) {
                    throw new IllegalStateException();
                }
                throw new PlatformRepositoryException("Injected migration failure for " + dbName);
            }
            return "11";
        }

        @Override
        public void seedTenantSettings(String dbName, StoredOrganizationSettings s) {
        }
    }

    private static final class InMemoryAuditRepo extends PlatformAuditRepository {

        private final List<StoredPlatformAuditEntry> rows = new ArrayList<>();
        private final AtomicInteger seq = new AtomicInteger();

        @Override
        public StoredPlatformAuditEntry insert(StoredPlatformAuditEntry entry) {
            seq.incrementAndGet();
            rows.add(entry);
            return entry;
        }
    }
}
