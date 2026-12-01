package app.resourcehub.platform;

import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.PlatformAdminAccount;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.platform.business.structs.TenantMigrationReport;
import app.resourcehub.platform.business.structs.UpdateOrganizationSettingsCommand;
import app.resourcehub.platform.repository.R;
import app.resourcehub.platform.repository.base.TenantConnectionRouter;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.TenantRouterPolicy;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TT-034 [PRU-03 / PRU-08 / AC-002 / ADR-016] — Router HikariCP LRU y Aislamiento Multi-BD Real")
class MultiTenantIsolationAndRouterPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-01T14:30:00Z"), ZoneOffset.UTC);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;

    @BeforeAll
    static void startPostgres() throws SQLException {
        POSTGRES.start();
        provisionRoles();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();
        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        XF.init(
            dbaApiDataSource,
            POSTGRES.getJdbcUrl(),
            ADMIN_USER,
            ADMIN_PASS,
            FIXED_CLOCK,
            null,
            null
        );
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-08 [AC-002 / ADR-016]: 2+ BDs físicas aisladas, HikariCP LRU acotado y migración por lotes")
    void shouldIsolateMultipleTenantDatabasesWithBoundedHikariLruAndBatchMigration() throws SQLException {
        PlatformAdminAccount pa = B.platformAuth().registerPlatformAdmin(
            "router-pa@platform.test", "Router Admin", "RouterPass2026!".toCharArray()
        );
        PlatformAuthTokenBundle bundle = B.platformAuth().login(
            new PlatformLoginCommand("router-pa@platform.test", "RouterPass2026!".toCharArray()),
            "corr-router-login"
        );
        ActorContext paActor = B.platformAuth().validateToken(bundle.accessToken());
        assertThat(paActor.userId()).isEqualTo(pa.id());

        Organization orgAlfa = B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand("alfa-hub", "Alfa Hub", "Europe/Madrid", "a@a.t", "Admin A", "P1!".toCharArray()),
            "corr-alfa"
        ).organization();
        Organization orgBeta = B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand("beta-hub", "Beta Hub", "America/Bogota", "b@b.t", "Admin B", "P2!".toCharArray()),
            "corr-beta"
        ).organization();
        Organization orgGamma = B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand("gamma-hub", "Gamma Hub", "UTC", "g@g.t", "Admin G", "P3!".toCharArray()),
            "corr-gamma"
        ).organization();

        // Bounded global HikariCP router: max 4 connections total, 2 per tenant (max 2 concurrent pools)
        TenantRouterPolicy boundedPolicy = new TenantRouterPolicy(
            4, 2, 2, Duration.ofMinutes(5), Duration.ofSeconds(10)
        );
        try (TenantConnectionRouter realRouter = new TenantConnectionRouter(
            boundedPolicy, POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS, FIXED_CLOCK
        )) {
            TenantConnectionRepository connRepo = new TenantConnectionRepository(realRouter, R.organization());

            DataSource alfaDs = connRepo.openTenantDataSource(orgAlfa.id());
            DataSource betaDs = connRepo.openTenantDataSource(orgBeta.id());

            var alfaSettingsRepo = new OrgSettingsRepository(alfaDs);
            var betaSettingsRepo = new OrgSettingsRepository(betaDs);
            assertThat(alfaSettingsRepo.findSingleton().orElseThrow().organizationId()).isEqualTo(orgAlfa.id());
            assertThat(alfaSettingsRepo.findSingleton().orElseThrow().timeZoneId()).isEqualTo("Europe/Madrid");
            assertThat(betaSettingsRepo.findSingleton().orElseThrow().organizationId()).isEqualTo(orgBeta.id());
            assertThat(betaSettingsRepo.findSingleton().orElseThrow().timeZoneId()).isEqualTo("America/Bogota");

            // Mutate alfa settings -> must NEVER bleed into beta DB
            var alfaBiz = new app.resourcehub.platform.business.logic.instance.OrgSettingsBusiness(
                alfaSettingsRepo, FIXED_CLOCK
            );
            ActorContext alfaAd = new ActorContext(
                UUID.randomUUID(), orgAlfa.id(), ActorType.USER, "AD",
                OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
            );
            alfaBiz.updateOrgSettings(
                alfaAd,
                orgAlfa.id(),
                new UpdateOrganizationSettingsCommand("Europe/London", "GBP", (short) 5, 90, 20, 10, 15, 24, 12, true)
            );
            assertThat(alfaSettingsRepo.findSingleton().orElseThrow().defaultCurrencyCode()).isEqualTo("GBP");
            assertThat(betaSettingsRepo.findSingleton().orElseThrow().defaultCurrencyCode()).isEqualTo("EUR");

            // Opening 3rd pool evicts LRU pool (alfa if beta was touched more recently) while respecting global cap 4
            betaSettingsRepo.findSingleton();
            DataSource gammaDs = connRepo.openTenantDataSource(orgGamma.id());
            assertThat(new OrgSettingsRepository(gammaDs).findSingleton().orElseThrow().organizationId())
                .isEqualTo(orgGamma.id());
            assertThat(realRouter.activePoolCount()).isLessThanOrEqualTo(2);
            assertThat(realRouter.totalReservedConnections()).isLessThanOrEqualTo(4);

            // Suspend beta -> reject routing to SUSPENDED tenant
            B.organization().suspendOrganization(paActor, orgBeta.id(), "corr-susp-beta");
            assertThatThrownBy(() -> connRepo.openTenantDataSource(orgBeta.id()))
                .isInstanceOf(PlatformRepositoryException.class)
                .hasMessageContaining("SUSPENDED");

            // Batch out-of-startup Flyway migration migrates alfa & gamma cleanly while isolating demo DB failure
            TenantMigrationReport report = B.multiTenantMigration().migrateActiveOrganizations(
                paActor, "corr-batch-mig"
            );
            assertThat(report.totalActive()).isEqualTo(3);
            assertThat(report.migratedCount()).isEqualTo(2);
            assertThat(report.failedCount()).isEqualTo(1);
            assertThat(report.failures()).hasSize(1);
            assertThat(report.failures().getFirst()).contains("resourcehub-demo");
        }
    }

    private static void provisionRoles() throws SQLException {
        try (Connection superConn = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
             Statement stmt = superConn.createStatement()) {
            stmt.execute("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'admin') THEN
                        CREATE ROLE admin WITH LOGIN SUPERUSER PASSWORD 'admin_test_pass';
                    END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'dba_api') THEN
                        CREATE ROLE dba_api WITH LOGIN PASSWORD 'dba_api_test_pass'
                            NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT NOREPLICATION NOBYPASSRLS;
                    END IF;
                END
                $$;
                """);
            stmt.execute("ALTER DATABASE resourcehub OWNER TO admin");
        }
    }

    private static Path resolveMigrationsDirectory() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve("db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate db/migration from " + Path.of("").toAbsolutePath());
    }

    private record SimpleDriverDataSource(String jdbcUrl, String username, String password) implements DataSource {
        @Override public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }
        @Override public Connection getConnection(String u, String p) throws SQLException {
            return DriverManager.getConnection(jdbcUrl, u, p);
        }
        @Override public PrintWriter getLogWriter() { return null; }
        @Override public void setLogWriter(PrintWriter out) {}
        @Override public void setLoginTimeout(int s) {}
        @Override public int getLoginTimeout() { return 0; }
        @Override public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }
        @Override public <T> T unwrap(Class<T> i) throws SQLException { throw new SQLException("Not a wrapper"); }
        @Override public boolean isWrapperFor(Class<?> i) { return false; }
    }
}
