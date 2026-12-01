package app.resourcehub.gateway;

import app.resourcehub.gateway.api.A;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.gateway.business.structs.GatewaySecurityAudit;
import app.resourcehub.gateway.repository.R;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.PlatformAdminAccount;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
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

@DisplayName("TT-035 [PRU-07 / PRU-08 / PRU-SEG-02 / D-43] — Aislamiento Multi-Host Gateway sobre PostgreSQL 16+")
class MultiHostIsolationPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-12-01T15:00:00Z"), ZoneOffset.UTC);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static final List<GatewaySecurityAudit> AUDITS = new ArrayList<>();

    @BeforeAll
    static void startPostgres() throws SQLException {
        POSTGRES.start();
        provisionRoles();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();

        DataSource dbaApiDs = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        app.resourcehub.platform.XF.init(
            dbaApiDs, POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS, FIXED_CLOCK, null, null
        );
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-SEG-02 + AC-002 E2E: host contra PG real bloquea 200005 tras suspender y 404/300001 cross-tenant")
    void shouldEnforceLivePostgresMultiHostIsolationAndDynamicSuspension() {
        PlatformAdminAccount pa = B.platformAuth().registerPlatformAdmin(
            "gw-pa@platform.test", "GW Admin", "GwPass2026!".toCharArray()
        );
        PlatformAuthTokenBundle bundle = B.platformAuth().login(
            new PlatformLoginCommand("gw-pa@platform.test", "GwPass2026!".toCharArray()),
            "corr-gw-login"
        );
        ActorContext paActor = B.platformAuth().validateToken(bundle.accessToken());
        assertThat(paActor.userId()).isEqualTo(pa.id());

        Organization orgAlfa = B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand("gw-alfa", "GW Alfa", "Europe/Madrid", "a@gw.t", "Ad A", "P1!".toCharArray()),
            "corr-gw-alfa"
        ).organization();
        Organization orgBeta = B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand("gw-beta", "GW Beta", "UTC", "b@gw.t", "Ad B", "P2!".toCharArray()),
            "corr-gw-beta"
        ).organization();

        XF.init(
            () -> B.errorCatalog().loadErrorCatalog(),
            FIXED_CLOCK,
            token -> {
                if ("jwt-alfa".equals(token)) {
                    return new ActorContext(
                        UUID.randomUUID(), orgAlfa.id(), ActorType.USER, "US",
                        OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                }
                if ("jwt-beta".equals(token)) {
                    return new ActorContext(
                        UUID.randomUUID(), orgBeta.id(), ActorType.USER, "US",
                        OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                }
                return null;
            },
            personId -> true,
            host -> true,
            AUDITS::add,
            slug -> B.organization().findBySlug(slug)
                .map(org -> new CachedOrganizationHost(
                    org.id(), org.slug(), org.status().name(), FIXED_CLOCK.instant()
                )),
            Duration.ofSeconds(30)
        );

        // 1. Valid JWT on its own host succeeds
        assertThat(A.edgeGateway().enforcePerimeter(new GatewayRequest(
            "gw-alfa.resourcehub.app",
            "/api/v1/app/resources",
            "GET",
            Map.of("Authorization", "Bearer jwt-alfa"),
            null
        ))).isEmpty();

        // 2. JWT of org-alfa against gw-beta.resourcehub.app -> 404 / 300001 + audited
        AUDITS.clear();
        GatewayResponse<Void> mismatch = A.edgeGateway().enforcePerimeter(new GatewayRequest(
            "gw-beta.resourcehub.app",
            "/api/v1/app/resources",
            "GET",
            Map.of("Authorization", "Bearer jwt-alfa", "X-Request-Id", "req-it-mismatch"),
            null
        )).orElseThrow();
        assertThat(mismatch.httpStatus()).isEqualTo(404);
        assertThat(mismatch.body().code()).isEqualTo(300001);
        assertThat(AUDITS).anySatisfy(a -> assertThat(a.errorCode()).isEqualTo(ErrorCode.NOT_FOUND));

        // 3. Suspend org-beta in PostgreSQL + invalidate cache -> next call blocked with 403 / 200005
        B.organization().suspendOrganization(paActor, orgBeta.id(), "corr-gw-susp");
        R.orgStatusCache().invalidate("gw-beta");
        GatewayResponse<Void> suspendedResp = A.edgeGateway().enforcePerimeter(new GatewayRequest(
            "gw-beta.resourcehub.app",
            "/api/v1/app/resources",
            "GET",
            Map.of("Authorization", "Bearer jwt-beta"),
            null
        )).orElseThrow();
        assertThat(suspendedResp.httpStatus()).isEqualTo(403);
        assertThat(suspendedResp.body().code()).isEqualTo(200005);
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
