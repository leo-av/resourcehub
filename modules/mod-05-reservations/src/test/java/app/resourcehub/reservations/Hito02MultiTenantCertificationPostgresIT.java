package app.resourcehub.reservations;

import static org.assertj.core.api.Assertions.assertThat;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.access.business.structs.UserSummary;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.platform.repository.base.TenantConnectionRouter;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.structs.TenantRouterPolicy;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.traceability.business.structs.AuditActorSummary;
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
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.HashMap;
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

@DisplayName("TT-043 [HITO-02 / PRU-06..08] — Certificación Multi-Tenant Física (org-alfa y org-beta) en PG 16+")
class Hito02MultiTenantCertificationPostgresIT {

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

    private static DataSource platformDataSource;

    @BeforeAll
    static void startPostgres() throws SQLException {
        POSTGRES.start();
        provisionRoles();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();
        platformDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
    }

    @AfterAll
    static void stopPostgres() {
        terminateTenantModules();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("HITO-02: org-alfa y org-beta operan sobre BDs físicas separadas con Gateway multi-host D-43")
    void shouldCertifyMultiTenantPhysicalDatabasesAndGatewayIsolationForHito02() throws Exception {
        app.resourcehub.platform.XF.init(
            platformDataSource,
            POSTGRES.getJdbcUrl(),
            ADMIN_USER,
            ADMIN_PASS,
            FIXED_CLOCK,
            null,
            null
        );

        app.resourcehub.platform.business.B.platformAuth().registerPlatformAdmin(
            "hito02-pa@platform.test", "PA Hito02", "Hito02Pass!".toCharArray()
        );
        PlatformAuthTokenBundle paTokens = app.resourcehub.platform.business.B.platformAuth().login(
            new PlatformLoginCommand("hito02-pa@platform.test", "Hito02Pass!".toCharArray()),
            "corr-hito02-login"
        );
        ActorContext paActor = app.resourcehub.platform.business.B.platformAuth()
            .validateToken(paTokens.accessToken());

        Organization orgAlfa = app.resourcehub.platform.business.B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand(
                "org-alfa-h2", "Organización Alfa", "Europe/Madrid", "a@alfa.test", "Ad Alfa", "P1!".toCharArray()
            ),
            "corr-h2-alfa"
        ).organization();

        Organization orgBeta = app.resourcehub.platform.business.B.provisioning().createAndProvision(
            paActor,
            new CreateOrganizationCommand(
                "org-beta-h2", "Organización Beta", "Europe/Madrid", "b@beta.test", "Ad Beta", "P2!".toCharArray()
            ),
            "corr-h2-beta"
        ).organization();

        app.resourcehub.gateway.XF.init(
            () -> app.resourcehub.platform.business.B.errorCatalog().loadErrorCatalog(),
            FIXED_CLOCK,
            null,
            null,
            null,
            audit -> { },
            slug -> app.resourcehub.platform.business.B.organization().findBySlug(slug)
                .map(org -> new CachedOrganizationHost(
                    org.id(), org.slug(), org.status().name(), FIXED_CLOCK.instant()
                )),
            Duration.ofSeconds(30)
        );

        TenantRouterPolicy policy = new TenantRouterPolicy(
            6, 2, 2, Duration.ofMinutes(5), Duration.ofSeconds(10)
        );

        try (TenantConnectionRouter router = new TenantConnectionRouter(
            policy, POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS, FIXED_CLOCK
        )) {
            TenantConnectionRepository connRepo = new TenantConnectionRepository(
                router, app.resourcehub.platform.repository.R.organization()
            );

            DataSource alfaDs = connRepo.openTenantDataSource(orgAlfa.id());
            wireTenantModules(alfaDs, FIXED_CLOCK);
            Reservation alfaReservation = createAndReserveInTenant(orgAlfa, "alfa-sala", "Sala Alfa");
            ActorContext alfaAppActor = new ActorContext(
                alfaReservation.holderId(), orgAlfa.id(), ActorType.USER, "US",
                OperationalScope.AMB_01_CLIENT, null, Set.of()
            );

            // Beta opens cleanly via physical TenantConnectionRouter -> zero leaked Alfa resources or bookings
            DataSource betaDs = connRepo.openTenantDataSource(orgBeta.id());
            wireTenantModules(betaDs, FIXED_CLOCK);
            assertThat(app.resourcehub.resources.business.B.resources().listAll()).isEmpty();
            Reservation betaReservation = createAndReserveInTenant(orgBeta, "beta-sala", "Sala Beta");
            assertThat(betaReservation.id()).isNotEqualTo(alfaReservation.id());
            assertThat(betaReservation.status()).isEqualTo(ReservationStatus.CONFIRMED);
            ActorContext betaAppActor = new ActorContext(
                betaReservation.holderId(), orgBeta.id(), ActorType.USER, "US",
                OperationalScope.AMB_01_CLIENT, null, Set.of()
            );
            assertThat(app.resourcehub.reservations.business.B.reservations()
                .listOwnReservations(betaAppActor, 1, 20).items())
                .hasSize(1);

            // Gateway perimeter verification for HITO-02 (D-42 + D-43 + PRU-SEG-02)
            assertThat(app.resourcehub.gateway.api.A.edgeGateway().enforcePerimeter(
                new GatewayRequest(
                    "org-alfa-h2.resourcehub.app",
                    "/api/v1/app/resources",
                    "GET",
                    Map.of("X-Request-Id", "req-hito02-alfa"),
                    null
                ),
                alfaAppActor,
                null
            )).isEmpty();

            GatewayResponse<Void> crossTenantBlocked = app.resourcehub.gateway.api.A.edgeGateway()
                .enforcePerimeter(
                    new GatewayRequest(
                        "org-beta-h2.resourcehub.app",
                        "/api/v1/app/resources",
                        "GET",
                        Map.of("X-Request-Id", "req-hito02-cross"),
                        null
                    ),
                    alfaAppActor,
                    null
                ).orElseThrow();
            assertThat(crossTenantBlocked.httpStatus()).isEqualTo(404);
            assertThat(crossTenantBlocked.body().code()).isEqualTo(300001);

            GatewayResponse<Void> scopeBlocked = app.resourcehub.gateway.api.A.edgeGateway()
                .enforcePerimeter(
                    new GatewayRequest(
                        "org-alfa-h2.resourcehub.app",
                        "/api/v1/console/users",
                        "GET",
                        Map.of("X-Request-Id", "req-hito02-scope"),
                        null
                    ),
                    alfaAppActor,
                    null
                ).orElseThrow();
            assertThat(scopeBlocked.httpStatus()).isEqualTo(403);
            assertThat(scopeBlocked.body().code()).isEqualTo(200003);
        }
    }

    private static Reservation createAndReserveInTenant(
        Organization org,
        String resourceCode,
        String resourceName
    ) {
        UserManagement admin = app.resourcehub.access.business.B.users().createConsoleUser(
            org.id(),
            new CreateConsoleUserCommand(
                UserRole.AD, "admin@" + org.slug() + ".test", "Admin " + org.slug(),
                "+34600111222", "AdminPass!".toCharArray(), null
            )
        );
        String adminToken = app.resourcehub.access.api.A.consoleAuth().login(
            new LocalAuthCommand(org.id(), admin.email(), "AdminPass!".toCharArray()),
            "login-admin-" + org.slug(),
            FIXED_CLOCK
        ).data().accessToken();
        ActorContext adminActor = app.resourcehub.access.business.B.auth().validateToken(adminToken);

        UserManagement client = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminActor,
            new CreateConsoleUserCommand(
                UserRole.US, "client@" + org.slug() + ".test", "Cliente " + org.slug(),
                "+34600111333", "ClientPass!".toCharArray(), null
            ),
            "create-client-" + org.slug(),
            FIXED_CLOCK
        ).data();

        ResourceType rt = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminActor,
            new CreateResourceTypeCommand("EQ-" + resourceCode, "Equipos", null, ResourceNature.EQUIPMENT),
            "rt-" + org.slug(),
            FIXED_CLOCK
        ).data();

        CatalogResource resource = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            adminActor,
            new CreateResourceCommand(rt.id(), resourceCode, resourceName, null, 1, false, false, null),
            "res-" + org.slug(),
            FIXED_CLOCK
        ).data();

        OrganizationContext orgCtx = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            adminActor,
            resource.id(),
            List.of(new WeeklyScheduleEntry(4, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)),
            "sched-" + org.slug(),
            FIXED_CLOCK
        );

        String appToken = app.resourcehub.access.api.A.appAuth().login(
            new LocalAuthCommand(org.id(), client.email(), "ClientPass!".toCharArray()),
            "login-app-" + org.slug(),
            FIXED_CLOCK
        ).data().accessToken();
        ActorContext clientActor = app.resourcehub.access.business.B.auth().validateToken(appToken);

        return app.resourcehub.reservations.api.A.appReservations().createReservation(
            clientActor,
            new CreateReservationCommand(
                null, null, null, null, null,
                List.of(new ReservationLineRequest(
                    resource.id(),
                    Instant.parse("2026-12-10T10:00:00Z"),
                    Instant.parse("2026-12-10T11:00:00Z"),
                    1
                ))
            ),
            orgCtx,
            "book-" + org.slug(),
            FIXED_CLOCK
        ).data();
    }

    private static void wireTenantModules(DataSource ds, Clock clock) {
        terminateTenantModules();
        app.resourcehub.platform.business.logic.instance.OrgSettingsBusiness tenantSettings =
            new app.resourcehub.platform.business.logic.instance.OrgSettingsBusiness(
                new app.resourcehub.platform.repository.logic.local.OrgSettingsRepository(ds),
                clock
            );
        app.resourcehub.access.XF.init(
            ds,
            clock,
            orgId -> tenantSettings.getOrgSettings(orgId).allowStandardUserSpaceBooking(),
            event -> app.resourcehub.resources.business.B.resources()
                .onUserPersonLinkDisabled(event.userId(), event.linkedPersonResourceId()),
            personId -> app.resourcehub.resources.business.B.resources()
                .getResourceDescriptor(personId)
                .status() == ResourceStatus.AVAILABLE
        );
        app.resourcehub.resources.XF.init(
            ds,
            clock,
            userId -> app.resourcehub.access.business.B.users().isUserActive(userId)
        );
        app.resourcehub.availability.XF.init(ds, clock);
        app.resourcehub.traceability.XF.init(ds, clock, actorIds -> {
            Map<UUID, UserSummary> summaries = app.resourcehub.access.business.B.auth()
                .resolveUserSummaries(actorIds);
            Map<UUID, AuditActorSummary> result = new HashMap<>();
            for (Map.Entry<UUID, UserSummary> entry : summaries.entrySet()) {
                UserSummary summary = entry.getValue();
                result.put(
                    entry.getKey(),
                    new AuditActorSummary(summary.userId(), summary.fullName(), summary.anonymized())
                );
            }
            return result;
        });
        XF.init(
            ds,
            clock,
            resourceId -> {
                CatalogResource resource = app.resourcehub.resources.business.B.resources()
                    .getResourceDescriptor(resourceId);
                return app.resourcehub.resources.business.B.resourceTypes()
                    .findById(resource.resourceTypeId())
                    .orElseThrow()
                    .nature();
            },
            userId -> app.resourcehub.access.business.B.users().isUserActive(userId),
            actorIds -> {
                Map<UUID, UserSummary> summaries = app.resourcehub.access.business.B.auth()
                    .resolveUserSummaries(actorIds);
                Map<UUID, ReservationActorSummary> result = new HashMap<>();
                for (Map.Entry<UUID, UserSummary> entry : summaries.entrySet()) {
                    UserSummary summary = entry.getValue();
                    result.put(
                        entry.getKey(),
                        new ReservationActorSummary(summary.userId(), summary.fullName(), summary.anonymized())
                    );
                }
                return result;
            },
            notification -> { }
        );
    }

    private static void terminateTenantModules() {
        XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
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
        throw new IllegalStateException("Could not locate db/migration");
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
