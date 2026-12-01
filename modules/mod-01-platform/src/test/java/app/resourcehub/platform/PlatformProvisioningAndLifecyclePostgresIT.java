package app.resourcehub.platform;

import app.resourcehub.platform.api.A;
import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.InitialTenantAdminSeed;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.OrganizationSettings;
import app.resourcehub.platform.business.structs.OrganizationStatus;
import app.resourcehub.platform.business.structs.PlatformAdminAccount;
import app.resourcehub.platform.business.structs.PlatformAuditPage;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.platform.business.structs.PlatformOrganizationDetail;
import app.resourcehub.platform.business.structs.ProvisioningStepCode;
import app.resourcehub.platform.business.structs.ProvisioningStepStatus;
import app.resourcehub.platform.business.structs.UpdateOrganizationSettingsCommand;
import app.resourcehub.platform.repository.R;
import app.resourcehub.platform.repository.logic.local.ErrorCatalogRepository;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAdminRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.logic.local.ProvisioningStepRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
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
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-032 & TT-033 [PRU-03 / AC-001] — Provisioning, Ciclo de Vida y Auditoria PA PostgreSQL")
class PlatformProvisioningAndLifecyclePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-01T10:00:00Z"), ZoneOffset.UTC);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;
    private static final AtomicBoolean FAIL_MIGRATE = new AtomicBoolean(false);
    private static final List<InitialTenantAdminSeed> SEEDED_ADMINS = new ArrayList<>();

    @BeforeAll
    static void startContainerAndMigrateCentralPlatform() throws SQLException {
        POSTGRES.start();
        provisionRoles();

        Path migrationsDir = resolveMigrationsDirectory();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + migrationsDir.toAbsolutePath())
            .load()
            .migrate();

        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        XF.init(
            dbaApiDataSource,
            POSTGRES.getJdbcUrl(),
            ADMIN_USER,
            ADMIN_PASS,
            FIXED_CLOCK,
            SEEDED_ADMINS::add,
            stepCode -> {
                if (stepCode == ProvisioningStepCode.MIGRATE && FAIL_MIGRATE.get()) {
                    throw new IllegalStateException("Simulated Postgres MIGRATE outage");
                }
            }
        );
    }

    @AfterAll
    static void stopContainer() {
        XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-03 [V11]: Crea provisioning_step (9), platform_admin (7) y audit append-only (9)")
    void shouldCreateV11TablesConstraintsAndAppendOnlyTrigger() throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection()) {
            assertThat(countTableColumns(conn, "platform_catalog", "provisioning_step")).isEqualTo(9);
            assertThat(countTableColumns(conn, "platform_catalog", "platform_admin")).isEqualTo(7);
            assertThat(countTableColumns(conn, "platform_catalog", "platform_audit_log")).isEqualTo(9);

            try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM pg_catalog.pg_constraint WHERE conname = 'fk_prov_step_org'"
            );
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                assertThat(rs.getInt(1)).isEqualTo(1);
            }
        }

        // Verify trigger RN-TRA-004 rejects UPDATE and DELETE on platform_audit_log
        var recorded = B.platformAudit().record(
            "corr-append-only", null, null, "IT_APPEND_ONLY", "ACCEPTED", null, "{}"
        );
        try (Connection conn = dbaApiDataSource.getConnection()) {
            try (PreparedStatement upd = conn.prepareStatement(
                "UPDATE platform_catalog.platform_audit_log SET outcome = 'REJECTED' WHERE id = ?"
            )) {
                upd.setObject(1, recorded.id());
                assertThatThrownBy(upd::executeUpdate)
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("55000"));
            }
            try (PreparedStatement del = conn.prepareStatement(
                "DELETE FROM platform_catalog.platform_audit_log WHERE id = ?"
            )) {
                del.setObject(1, recorded.id());
                assertThatThrownBy(del::executeUpdate)
                    .isInstanceOf(SQLException.class)
                    .satisfies(ex -> assertThat(((SQLException) ex).getSQLState()).isEqualTo("55000"));
            }
        }
    }

    @Test
    @DisplayName("AC-001 E2E: fallo MIGRATE, resume BD real, settings MG/AD y DROP DATABASE al archivar")
    void shouldProvisionTenantDatabaseIdempotentlyUpdateSettingsAndDropDatabaseOnArchive() throws SQLException {
        PlatformAdminAccount pa = B.platformAuth().registerPlatformAdmin(
            "root@platform.resourcehub.test", "Platform Root", "RootPass2026!".toCharArray()
        );
        PlatformAuthTokenBundle bundle = A.platformAuth().login(
            new PlatformLoginCommand("root@platform.resourcehub.test", "RootPass2026!".toCharArray()),
            "req-pa-login",
            FIXED_CLOCK
        ).data();
        ActorContext paActor = B.platformAuth().validateToken(bundle.accessToken());
        assertThat(paActor.userId()).isEqualTo(pa.id());
        assertThat(paActor.actorType()).isEqualTo(ActorType.PLATFORM_ADMIN);

        // Step 3 fault injection -> DB created but MIGRATE fails
        FAIL_MIGRATE.set(true);
        CreateOrganizationCommand cmd = new CreateOrganizationCommand(
            "org-alfa",
            "Organizacion Alfa",
            "Europe/Madrid",
            "admin@org-alfa.test",
            "Admin Alfa",
            "AlfaSecret1!".toCharArray()
        );
        PlatformBusinessException failEx = catchThrowableOfType(
            () -> A.platformOrganizations().createOrganization(paActor, cmd, "req-create-fail", FIXED_CLOCK),
            PlatformBusinessException.class
        );
        assertThat(failEx.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);

        Organization failedOrg = B.organization().findBySlug("org-alfa").orElseThrow();
        assertThat(failedOrg.status()).isEqualTo(OrganizationStatus.PROVISIONING);
        assertThat(R.tenantDbAdmin().databaseExists(failedOrg.dbName())).isTrue();

        PlatformOrganizationDetail partialDetail = A.platformOrganizations()
            .getOrganization(paActor, failedOrg.id(), "req-get-partial", FIXED_CLOCK)
            .data();
        assertThat(partialDetail.steps().get(0).status()).isEqualTo(ProvisioningStepStatus.COMPLETED);
        assertThat(partialDetail.steps().get(1).status()).isEqualTo(ProvisioningStepStatus.COMPLETED);
        assertThat(partialDetail.steps().get(2).status()).isEqualTo(ProvisioningStepStatus.FAILED);
        assertThat(partialDetail.steps().get(2).attemptCount()).isEqualTo(1);

        // Clear outage -> resume applies V1 + V3..V10 exclusively inside resourcehub_org_alfa_db
        FAIL_MIGRATE.set(false);
        SEEDED_ADMINS.clear();
        PlatformOrganizationDetail activeDetail = A.platformOrganizations()
            .resumeProvisioning(paActor, failedOrg.id(), cmd, "req-resume-ok", FIXED_CLOCK)
            .data();
        assertThat(activeDetail.organization().status()).isEqualTo(OrganizationStatus.ACTIVE);
        assertThat(activeDetail.steps())
            .allSatisfy(s -> assertThat(s.status()).isEqualTo(ProvisioningStepStatus.COMPLETED));
        assertThat(SEEDED_ADMINS).hasSize(1);

        // Verify isolated tenant DB has org_config populated and NO platform_catalog.organization table
        String tenantJdbcUrl = R.tenantDbAdmin().buildTenantJdbcUrl(failedOrg.dbName());
        DataSource tenantDbaApiDs = new SimpleDriverDataSource(tenantJdbcUrl, DBA_API_USER, DBA_API_PASS);
        try (Connection tenantConn = tenantDbaApiDs.getConnection();
             PreparedStatement checkPlat = tenantConn.prepareStatement(
                 "SELECT COUNT(*) FROM information_schema.tables "
                     + "WHERE table_schema = 'platform_catalog' AND table_name = 'organization'"
             );
             ResultSet rs = checkPlat.executeQuery()) {
            rs.next();
            assertThat(rs.getInt(1)).isZero();
        }

        // Verify Console Organization Settings on real tenant DB (MG read ok, MG write denied, AD write persisted)
        R.init(
            new OrganizationRepository(dbaApiDataSource),
            new ErrorCatalogRepository(dbaApiDataSource),
            new OrgSettingsRepository(tenantDbaApiDs),
            new ProvisioningStepRepository(dbaApiDataSource),
            new PlatformAdminRepository(dbaApiDataSource),
            new PlatformAuditRepository(dbaApiDataSource),
            new TenantDatabaseAdminRepository(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS, ADMIN_USER)
        );
        B.init(FIXED_CLOCK, SEEDED_ADMINS::add, null);
        A.init();

        ActorContext mgActor = new ActorContext(
            UUID.randomUUID(), failedOrg.id(), ActorType.USER, "MG",
            OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext adActor = new ActorContext(
            UUID.randomUUID(), failedOrg.id(), ActorType.USER, "AD",
            OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        OrganizationSettings mgSettings = A.consoleOrgSettings()
            .getSettings(mgActor, failedOrg.id(), "req-mg-read", FIXED_CLOCK)
            .data();
        assertThat(mgSettings.organizationId()).isEqualTo(failedOrg.id());
        assertThat(mgSettings.defaultCurrencyCode()).isEqualTo("EUR");

        UpdateOrganizationSettingsCommand updateCmd = new UpdateOrganizationSettingsCommand(
            "America/Mexico_City", "MXN", (short) 4, 180, 30, 10, 45, 48, 24, true
        );
        PlatformBusinessException mgDenied = catchThrowableOfType(
            () -> A.consoleOrgSettings().updateSettings(mgActor, failedOrg.id(), updateCmd, "req-mg-upd", FIXED_CLOCK),
            PlatformBusinessException.class
        );
        assertThat(mgDenied.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        OrganizationSettings updated = A.consoleOrgSettings()
            .updateSettings(adActor, failedOrg.id(), updateCmd, "req-ad-upd", FIXED_CLOCK)
            .data();
        assertThat(updated.timeZoneId()).isEqualTo("America/Mexico_City");
        assertThat(updated.defaultCurrencyCode()).isEqualTo("MXN");
        assertThat(updated.allowStandardUserSpaceBooking()).isTrue();

        // Lifecycle transitions: suspend -> reactivate -> archive (physically DROPs tenant DB)
        Organization suspended = A.platformOrganizations()
            .suspendOrganization(paActor, failedOrg.id(), "req-susp", FIXED_CLOCK)
            .data();
        assertThat(suspended.status()).isEqualTo(OrganizationStatus.SUSPENDED);

        Organization reactivated = A.platformOrganizations()
            .reactivateOrganization(paActor, failedOrg.id(), "req-react", FIXED_CLOCK)
            .data();
        assertThat(reactivated.status()).isEqualTo(OrganizationStatus.ACTIVE);

        Organization archived = A.platformOrganizations()
            .archiveOrganization(paActor, failedOrg.id(), "req-arch", FIXED_CLOCK)
            .data();
        assertThat(archived.status()).isEqualTo(OrganizationStatus.ARCHIVED);
        assertThat(archived.archivedAt()).isNotNull();
        assertThat(R.tenantDbAdmin().databaseExists(failedOrg.dbName())).isFalse();

        // Audit trail retains every platform operation (ACCEPTED and REJECTED)
        PlatformAuditPage auditPage = B.platformAudit().listAuditLogs(paActor, 1, 50);
        assertThat(auditPage.totalItems()).isGreaterThanOrEqualTo(5L);
    }

    private static int countTableColumns(Connection conn, String schema, String table) throws SQLException {
        String sql = "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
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

        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }

        @Override
        public Connection getConnection(String user, String pass) throws SQLException {
            return DriverManager.getConnection(jdbcUrl, user, pass);
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("Not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
