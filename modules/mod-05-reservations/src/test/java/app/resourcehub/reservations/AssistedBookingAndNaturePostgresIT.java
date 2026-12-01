package app.resourcehub.reservations;

import app.resourcehub.access.business.structs.AuthTokenBundle;
import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.IdentityStatus;
import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.PatchConsoleUserCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.access.business.structs.UserSummary;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.BackOfficeReservation;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.traceability.business.structs.AuditActorSummary;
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
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-028 [PRU-01/03/05/06/09] — Reserva asistida /console, DTD-005 y matriz PERSON/SPACE en Postgres 16.6")
class AssistedBookingAndNaturePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final String DEMO_HOST = "resourcehub-demo.resourcehub.app";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-27T17:00:00Z"), ZoneOffset.UTC);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;

    @BeforeAll
    static void startPostgresAndWireModules() throws SQLException {
        POSTGRES.start();
        provisionRoles(POSTGRES);
        migrateAllSchemas(POSTGRES);
        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        wireAllModules(dbaApiDataSource);
    }

    @AfterAll
    static void stopPostgres() {
        terminateAllModules();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("CU-RES-005, CU-RES-007, AC-006, AC-008 y DTD-005 end-to-end en PostgreSQL 16.6")
    void shouldEnforceAssistedBookingD12NatureMatrixAndHydratedConsoleListingInPostgres() throws SQLException {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(
            org.id(),
            org.slug(),
            org.initialTimeZoneId()
        );

        // 1. Seed AD inicial + alta de MG, EM (especialista vinculado a PERSON) y US activos en Vault/Identity
        app.resourcehub.access.business.B.users().createConsoleUser(
            org.id(),
            new CreateConsoleUserCommand(
                UserRole.AD,
                "admin.tt028@demo.test",
                "Admin Principal",
                "+34 600000101",
                "AdminPass2026!".toCharArray(),
                null
            )
        );
        ActorContext adminActor = loginConsoleActor(org.id(), "admin.tt028@demo.test", "AdminPass2026!");

        UserManagement managerUser = createConsoleUser(
            adminActor,
            UserRole.MG,
            "manager.tt028@demo.test",
            "Gestor Consola",
            "ManagerPass2026!"
        );
        ActorContext managerActor = loginConsoleActor(org.id(), "manager.tt028@demo.test", "ManagerPass2026!");

        UserManagement employeeUser = createConsoleUser(
            adminActor,
            UserRole.EM,
            "specialist.tt028@demo.test",
            "Dra. Elena Especialista",
            "EmployeePass2026!"
        );
        ActorContext employeeClientActor = loginAppActor(org.id(), "specialist.tt028@demo.test", "EmployeePass2026!");

        UserManagement clientUser = createConsoleUser(
            adminActor,
            UserRole.US,
            "client.tt028@demo.test",
            "Cliente Activo",
            "ClientPass2026!"
        );
        ActorContext usClientActor = loginAppActor(org.id(), "client.tt028@demo.test", "ClientPass2026!");

        UserManagement inactiveHolderUser = createConsoleUser(
            adminActor,
            UserRole.US,
            "inactive.tt028@demo.test",
            "Titular Deshabilitado",
            "InactivePass2026!"
        );
        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminActor,
            inactiveHolderUser.id(),
            new PatchConsoleUserCommand(UserRole.US, IdentityStatus.INACTIVE, null, false),
            "req-disable-holder",
            FIXED_CLOCK
        );

        // 2. Tipos y recursos SPACE + PERSON vinculados y con agenda semanal del lunes
        ResourceType spaceType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            managerActor,
            new CreateResourceTypeCommand("SALA_TT028", "Salas Reuniones", "CU-RES-007", ResourceNature.SPACE),
            "req-type-space",
            FIXED_CLOCK
        ).data();
        ResourceType personType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            managerActor,
            new CreateResourceTypeCommand("ESPECIALISTA_TT028", "Especialistas", "CU-RES-005", ResourceNature.PERSON),
            "req-type-person",
            FIXED_CLOCK
        ).data();

        CatalogResource spaceResource = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(spaceType.id(), "SALA-28", "Sala 28", "Espacio", 6, false, false, null),
            "req-res-space",
            FIXED_CLOCK
        ).data();
        CatalogResource personResource = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(
                personType.id(),
                "ESP-28",
                "Agenda Dra. Elena",
                "Persona",
                1,
                false,
                false,
                employeeUser.id()
            ),
            "req-res-person",
            FIXED_CLOCK
        ).data();

        UserManagement linkedEmployee = app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminActor,
            employeeUser.id(),
            new PatchConsoleUserCommand(null, null, personResource.id(), false),
            "req-link-specialist",
            FIXED_CLOCK
        ).data();
        assertThat(linkedEmployee.linkedPersonResourceId()).isEqualTo(personResource.id());

        List<WeeklyScheduleEntry> mondaySchedule = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            managerActor, spaceResource.id(), mondaySchedule, "req-sched-space", FIXED_CLOCK
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            managerActor, personResource.id(), mondaySchedule, "req-sched-person", FIXED_CLOCK
        );

        Instant t09 = Instant.parse("2026-11-30T09:00:00Z");
        Instant t10 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t11 = Instant.parse("2026-11-30T11:00:00Z");
        Instant t12 = Instant.parse("2026-11-30T12:00:00Z");
        Instant t13 = Instant.parse("2026-11-30T13:00:00Z");

        // 3. CU-RES-007 + AC-008: con allow_standard_user_space_booking = false, US -> 403/200004 en SPACE; EM -> OK
        assertReservationProblem(
            () -> A.appReservations().createReservation(
                usClientActor,
                new CreateReservationCommand(spaceResource.id(), t09, t10, 1, null),
                orgContext,
                "req-us-space-denied",
                FIXED_CLOCK
            ),
            "/api/v1/app/reservations",
            "POST",
            "req-us-space-denied",
            403,
            200004
        );

        ResponseWrapper<Reservation> emSpaceReservation = A.appReservations().createReservation(
            employeeClientActor,
            new CreateReservationCommand(spaceResource.id(), t09, t10, 1, null),
            orgContext,
            "req-em-space-ok",
            FIXED_CLOCK
        );
        assertThat(emSpaceReservation.code()).isZero();
        assertThat(emSpaceReservation.data().status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Habilitar allow_standard_user_space_booking = TRUE en PostgreSQL -> US ya puede reservar SPACE
        enableStandardUserSpaceBookingInPostgres(POSTGRES);
        ResponseWrapper<Reservation> usSpaceAllowed = A.appReservations().createReservation(
            usClientActor,
            new CreateReservationCommand(spaceResource.id(), t10, t11, 1, null),
            orgContext,
            "req-us-space-enabled",
            FIXED_CLOCK
        );
        assertThat(usSpaceAllowed.code()).isZero();
        assertThat(usSpaceAllowed.data().holderId()).isEqualTo(clientUser.id());

        // 4. AC-006 + RN-ACC-002: MG en /console rechaza titular inactivo y crea reserva asistida para US en PERSON
        assertReservationProblem(
            () -> A.consoleReservations().createReservation(
                managerActor,
                new CreateReservationCommand(personResource.id(), t11, t12, 1, inactiveHolderUser.id()),
                orgContext,
                "req-assisted-inactive",
                FIXED_CLOCK
            ),
            "/api/v1/console/reservations",
            "POST",
            "req-assisted-inactive",
            400,
            100001
        );

        ResponseWrapper<Reservation> assistedPerson = A.consoleReservations().createReservation(
            managerActor,
            new CreateReservationCommand(personResource.id(), t11, t12, 1, clientUser.id()),
            orgContext,
            "req-assisted-person",
            FIXED_CLOCK
        );
        assertThat(assistedPerson.code()).isZero();
        assertThat(assistedPerson.data().requesterId()).isEqualTo(managerUser.id());
        assertThat(assistedPerson.data().holderId()).isEqualTo(clientUser.id());
        assertThat(assistedPerson.data().originScope()).isEqualTo(OperationalScope.AMB_03_MANAGEMENT);

        // 5. DTD-005 GET /console/reservations: listado hidratado O(1) con requesterSummary y holderSummary sin PII en BD
        ResponseWrapper<PageResponse<BackOfficeReservation>> consolePage = A.consoleReservations().listReservations(
            managerActor,
            clientUser.id(),
            1,
            20,
            "req-console-list",
            FIXED_CLOCK
        );
        assertThat(consolePage.code()).isZero();
        assertThat(consolePage.data().totalItems()).isEqualTo(2L);
        BackOfficeReservation assistedItem = consolePage.data().items().stream()
            .filter(item -> item.reservation().id().equals(assistedPerson.data().id()))
            .findFirst()
            .orElseThrow();
        assertThat(assistedItem.requesterSummary().userId()).isEqualTo(managerUser.id());
        assertThat(assistedItem.requesterSummary().displayName()).isEqualTo("Gestor Consola");
        assertThat(assistedItem.holderSummary().userId()).isEqualTo(clientUser.id());
        assertThat(assistedItem.holderSummary().displayName()).isEqualTo("Cliente Activo");

        // 6. CU-RES-005 + RN-ACC-003: deshabilitar usuario especialista inhabilita su recurso PERSON (500301)
        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminActor,
            employeeUser.id(),
            new PatchConsoleUserCommand(UserRole.EM, IdentityStatus.INACTIVE, null, false),
            "req-disable-specialist",
            FIXED_CLOCK
        );
        CatalogResource synchronizedPerson = app.resourcehub.resources.business.B.resources()
            .getResourceDescriptor(personResource.id());
        assertThat(synchronizedPerson.status()).isEqualTo(ResourceStatus.DISABLED);

        assertReservationProblem(
            () -> A.appReservations().createReservation(
                usClientActor,
                new CreateReservationCommand(personResource.id(), t12, t13, 1, null),
                orgContext,
                "req-person-disabled",
                FIXED_CLOCK
            ),
            "/api/v1/app/reservations",
            "POST",
            "req-person-disabled",
            422,
            500301
        );

        // 7. Auditoria dual y ausencia de PII en esquema reservation.*
        assertAuditLoggedAndNoPiiInReservationSchema();
    }

    private static UserManagement createConsoleUser(
        ActorContext adminActor,
        UserRole role,
        String userAddress,
        String personLabel,
        String secret
    ) {
        return app.resourcehub.access.api.A.consoleUsers().createUser(
            adminActor,
            new CreateConsoleUserCommand(role, userAddress, personLabel, "+34 600000199", secret.toCharArray(), null),
            "req-create-" + role.name().toLowerCase(),
            FIXED_CLOCK
        ).data();
    }

    private static ActorContext loginConsoleActor(UUID orgId, String address, String secret) {
        AuthTokenBundle tokens = app.resourcehub.access.api.A.consoleAuth().login(
            new LocalAuthCommand(orgId, address, secret.toCharArray()),
            "req-login-console",
            FIXED_CLOCK
        ).data();
        return app.resourcehub.access.business.B.auth().validateToken(tokens.accessToken());
    }

    private static ActorContext loginAppActor(UUID orgId, String address, String secret) {
        AuthTokenBundle tokens = app.resourcehub.access.api.A.appAuth().login(
            new LocalAuthCommand(orgId, address, secret.toCharArray()),
            "req-login-app",
            FIXED_CLOCK
        ).data();
        return app.resourcehub.access.business.B.auth().validateToken(tokens.accessToken());
    }

    private static void assertReservationProblem(
        Runnable action,
        String path,
        String method,
        String requestId,
        int expectedHttp,
        int expectedCode
    ) {
        ReservationsBusinessException ex = catchThrowableOfType(ReservationsBusinessException.class, action::run);
        assertThat(ex).isNotNull();
        GatewayResponse<Void> gw = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, path, method, Map.of("X-Request-Id", requestId), null),
            A.consoleReservations().toInternalProblem(ex, path, requestId)
        );
        assertThat(gw.httpStatus()).isEqualTo(expectedHttp);
        assertThat(gw.body().code()).isEqualTo(expectedCode);
    }

    private static void assertAuditLoggedAndNoPiiInReservationSchema() throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection()) {
            try (PreparedStatement auditStmt = conn.prepareStatement(
                "SELECT outcome FROM traceability.audit_log WHERE correlation_id = ?"
            )) {
                auditStmt.setString(1, "req-assisted-person");
                try (ResultSet rs = auditStmt.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("outcome")).isEqualTo("ACCEPTED");
                }
            }
            try (PreparedStatement piiStmt = conn.prepareStatement("""
                SELECT COUNT(*)
                FROM information_schema.columns
                WHERE table_schema = 'reservations'
                  AND column_name IN ('email', 'full_name', 'phone', 'dni', 'tax_id', 'password_hash')
                """
            );
                 ResultSet rs = piiStmt.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }
    }

    private static void enableStandardUserSpaceBookingInPostgres(PostgreSQLContainer container) throws SQLException {
        try (Connection conn = DriverManager.getConnection(
            container.getJdbcUrl(), ADMIN_USER, ADMIN_PASS
        );
             Statement stmt = conn.createStatement()) {
            stmt.executeUpdate("UPDATE org_config.organization_settings SET allow_standard_user_space_booking = TRUE");
        }
    }

    private static void wireAllModules(DataSource ds) {
        terminateAllModules();
        app.resourcehub.platform.XF.init(ds);
        app.resourcehub.gateway.XF.init(FIXED_CLOCK);
        app.resourcehub.access.XF.init(
            ds,
            FIXED_CLOCK,
            orgId -> app.resourcehub.platform.business.B.orgSettings()
                .getOrgSettings(orgId)
                .allowStandardUserSpaceBooking(),
            event -> app.resourcehub.resources.business.B.resources()
                .onUserPersonLinkDisabled(event.userId(), event.linkedPersonResourceId()),
            personId -> app.resourcehub.resources.business.B.resources()
                .getResourceDescriptor(personId)
                .status() == ResourceStatus.AVAILABLE
        );
        app.resourcehub.resources.XF.init(
            ds,
            FIXED_CLOCK,
            userId -> app.resourcehub.access.business.B.users().isUserActive(userId)
        );
        app.resourcehub.availability.XF.init(ds, FIXED_CLOCK);
        app.resourcehub.traceability.XF.init(ds, FIXED_CLOCK, actorIds -> {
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
            FIXED_CLOCK,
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
            }
        );
    }

    private static void terminateAllModules() {
        XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.platform.XF.terminate();
    }

    private static void migrateAllSchemas(PostgreSQLContainer container) {
        Flyway.configure()
            .dataSource(container.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();
    }

    private static void provisionRoles(PostgreSQLContainer container) throws SQLException {
        try (Connection superConn = DriverManager.getConnection(
            container.getJdbcUrl(), container.getUsername(), container.getPassword()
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
