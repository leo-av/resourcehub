package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.repository.R;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.PatchResourceCommand;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.resources.business.structs.ResourcesBusinessException;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.shared.business.structs.TimeInterval;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@DisplayName("TT-044 & TT-045 [PRU-03/04/05/09 / RN-CAT-003] — Capacidad múltiple, GiST parcial y concurrencia PG 16.6")
class CapacityMultiplePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final String DEMO_HOST = "resourcehub-demo.resourcehub.app";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-27T18:00:00Z"), ZoneOffset.UTC);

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
        app.resourcehub.platform.XF.init(dbaApiDataSource);
        app.resourcehub.gateway.XF.init(FIXED_CLOCK);
        app.resourcehub.access.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.resources.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.availability.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.traceability.XF.init(dbaApiDataSource, FIXED_CLOCK, actorIds -> Map.of());
        XF.init(dbaApiDataSource, FIXED_CLOCK);
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("RN-CAT-003: reserva progresiva, ventanas restantes, PATCH capacity y exclusividad GiST")
    void shouldEnforceMultipleCapacitySweepLinePartialGistAndCatalogShrinkGuard() throws SQLException {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext manager = new ActorContext(
            UUID.fromString("01936e00-0001-7000-8000-000000000001"),
            org.id(), ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext client1 = new ActorContext(
            UUID.fromString("01936e00-0002-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext client2 = new ActorContext(
            UUID.fromString("01936e00-0003-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );

        ResourceType roomType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            manager,
            new CreateResourceTypeCommand("COWORK_CAP", "Espacio Coworking", "Prueba RN-CAT-003", ResourceNature.SPACE),
            "req-cap-type",
            FIXED_CLOCK
        ).data();
        CatalogResource coworking = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(roomType.id(), "COW-10", "Zona Coworking 10", "10 plazas", 10, false, false, null),
            "req-cap-res-10",
            FIXED_CLOCK
        ).data();
        CatalogResource exclusiveRoom = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(roomType.id(), "SALA-1", "Sala Exclusiva 1", "1 plaza", 1, false, false, null),
            "req-cap-res-1",
            FIXED_CLOCK
        ).data();

        List<WeeklyScheduleEntry> mondayHours = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(15, 0), null, null)
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            manager, coworking.id(), mondayHours, "req-cap-sched-10", FIXED_CLOCK
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            manager, exclusiveRoom.id(), mondayHours, "req-cap-sched-1", FIXED_CLOCK
        );

        Instant dayStart = Instant.parse("2026-11-30T08:00:00Z");
        Instant s10 = Instant.parse("2026-11-30T09:00:00Z");
        Instant s1030 = Instant.parse("2026-11-30T09:30:00Z");
        Instant e1130 = Instant.parse("2026-11-30T10:30:00Z");
        Instant e12 = Instant.parse("2026-11-30T11:00:00Z");
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z");
        Instant dayEnd = Instant.parse("2026-11-30T14:00:00Z");

        Reservation first = A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(coworking.id(), s10, e12, 6, null),
            orgContext,
            "corr-cap-1",
            FIXED_CLOCK
        ).data();
        assertThat(first.status()).isEqualTo(ReservationStatus.CONFIRMED);

        Reservation second = A.appReservations().createReservation(
            client2,
            new CreateReservationCommand(coworking.id(), s1030, e1130, 4, null),
            orgContext,
            "corr-cap-2",
            FIXED_CLOCK
        ).data();
        assertThat(second.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Verificar en PostgreSQL is_exclusive = FALSE y unidades solicitadas
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT requested_units, is_exclusive FROM reservations.reservation_line "
                     + "WHERE resource_id = ? AND status = 'ACTIVE' ORDER BY requested_units DESC"
             )) {
            ps.setObject(1, coworking.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt("requested_units")).isEqualTo(6);
                assertThat(rs.getBoolean("is_exclusive")).isFalse();
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt("requested_units")).isEqualTo(4);
                assertThat(rs.getBoolean("is_exclusive")).isFalse();
                assertThat(rs.next()).isFalse();
            }
        }

        // Disponibilidad efectiva refleja ventanas libres y capacidad remanente
        EffectiveAvailability avail = A.appReservations().getEffectiveAvailability(
            client1, coworking.id(), dayStart, dayEnd, orgContext, "req-cap-avail", FIXED_CLOCK
        ).data();
        assertThat(avail.capacity()).isEqualTo(10);
        assertThat(avail.availableWindows()).containsExactly(
            new TimeInterval(dayStart, s1030),
            new TimeInterval(e1130, dayEnd)
        );
        assertThat(avail.availableCapacityWindows()).containsExactly(
            new EffectiveAvailability.CapacityWindow(dayStart, s10, 10),
            new EffectiveAvailability.CapacityWindow(s10, s1030, 4),
            new EffectiveAvailability.CapacityWindow(e1130, e12, 4),
            new EffectiveAvailability.CapacityWindow(e12, dayEnd, 10)
        );

        // Solicitar +1 plaza en [10:30, 11:30) -> Triple Asercion: GW 409/400502, BD intacta, audit REQUIRES_NEW
        Throwable capErr = catchThrowable(() -> A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(coworking.id(), s1030, e1130, 1, null),
            orgContext,
            "corr-cap-exceed",
            FIXED_CLOCK
        ));
        assertThat(capErr).isInstanceOf(ReservationsBusinessException.class);
        ReservationsBusinessException capEx = (ReservationsBusinessException) capErr;
        assertThat(capEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);
        GatewayResponse<Void> gwCapErr = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations", "POST",
                Map.of("X-Request-Id", "corr-cap-exceed"), null),
            A.appReservations().toInternalProblem(capEx, "/api/v1/app/reservations", "corr-cap-exceed")
        );
        assertThat(gwCapErr.httpStatus()).isEqualTo(409);
        assertThat(gwCapErr.body().code()).isEqualTo(400502);

        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM reservations.reservation_line WHERE resource_id = ? AND status = 'ACTIVE'"
             )) {
            ps.setObject(1, coworking.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(2);
            }
        }
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT outcome, rejection_category FROM traceability.audit_log WHERE correlation_id = ?"
             )) {
            ps.setString(1, "corr-cap-exceed");
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("outcome")).isEqualTo("REJECTED");
                assertThat(rs.getString("rejection_category")).isEqualTo("BOOKING_CAPACITY_EXCEEDED");
            }
        }

        // Reserva adyacente [12:00, 13:00) por 10 plazas permitida
        Reservation adj = A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(coworking.id(), e12, e13, 10, null),
            orgContext,
            "corr-cap-adj",
            FIXED_CLOCK
        ).data();
        assertThat(adj.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // TT-044: reducir capacity por debajo del pico futuro (10 -> 9) rechazado con 409 / 400502
        Throwable shrinkErr = catchThrowable(() -> app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager,
            coworking.id(),
            new PatchResourceCommand(9, null),
            "corr-patch-shrink-fail",
            FIXED_CLOCK
        ));
        assertThat(shrinkErr).isInstanceOf(ResourcesBusinessException.class);
        ResourcesBusinessException shrinkEx = (ResourcesBusinessException) shrinkErr;
        assertThat(shrinkEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);
        GatewayResponse<Void> gwShrinkErr = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, "/api/v1/console/resources/" + coworking.id(), "PATCH",
                Map.of("X-Request-Id", "corr-patch-shrink-fail"), null),
            app.resourcehub.resources.api.A.consoleCatalog().toInternalProblem(
                shrinkEx, "/api/v1/console/resources/" + coworking.id(), "corr-patch-shrink-fail"
            )
        );
        assertThat(gwShrinkErr.httpStatus()).isEqualTo(409);
        assertThat(gwShrinkErr.body().code()).isEqualTo(400502);

        // Reducir exactamente al pico comprometido (10) si es valido; aumentar (12) y bajar a 10 tambien
        CatalogResource expanded = app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager, coworking.id(), new PatchResourceCommand(12, null), "corr-patch-up", FIXED_CLOCK
        ).data();
        assertThat(expanded.capacity()).isEqualTo(12);
        CatalogResource clamped = app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager, coworking.id(), new PatchResourceCommand(10, null), "corr-patch-exact", FIXED_CLOCK
        ).data();
        assertThat(clamped.capacity()).isEqualTo(10);

        // Modificacion respetando capacidad: subir 4 -> 5 falla (6 + 5 > 10), bajar 4 -> 3 ok
        Throwable modFail = catchThrowable(() -> A.appReservations().modifyReservation(
            client2,
            second.id(),
            new ModifyReservationCommand(List.of(new ReservationLineRequest(coworking.id(), s1030, e1130, 5))),
            orgContext,
            "corr-cap-mod-fail",
            FIXED_CLOCK
        ));
        assertThat(modFail).isInstanceOf(ReservationsBusinessException.class);
        assertThat(((ReservationsBusinessException) modFail).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        Reservation reduced = A.appReservations().modifyReservation(
            client2,
            second.id(),
            new ModifyReservationCommand(List.of(new ReservationLineRequest(coworking.id(), s1030, e1130, 3))),
            orgContext,
            "corr-cap-mod-ok",
            FIXED_CLOCK
        ).data();
        assertThat(reduced.lines().get(0).requestedUnits()).isEqualTo(3);

        // Recurso exclusivo capacity = 1: is_exclusive = TRUE y GiST excl_res_line_active_overlap activo (400501)
        A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(exclusiveRoom.id(), s10, e12, 1, null),
            orgContext,
            "corr-excl-1",
            FIXED_CLOCK
        );
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT is_exclusive FROM reservations.reservation_line WHERE resource_id = ? AND status = 'ACTIVE'"
             )) {
            ps.setObject(1, exclusiveRoom.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getBoolean("is_exclusive")).isTrue();
            }
        }
        Throwable exclErr = catchThrowable(() -> A.appReservations().createReservation(
            client2,
            new CreateReservationCommand(exclusiveRoom.id(), s1030, e1130, 1, null),
            orgContext,
            "corr-excl-conflict",
            FIXED_CLOCK
        ));
        assertThat(exclErr).isInstanceOf(ReservationsBusinessException.class);
        assertThat(((ReservationsBusinessException) exclErr).getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
    }

    @Test
    @DisplayName("PRU-09: 20 hilos simultáneos por 5 plazas -> 5 CONFIRMED (201) y 15 409 (400502)")
    void shouldEnforceConcurrentCapacityLimitWithoutDeadlocksOrOverbooking() throws Exception {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext manager = new ActorContext(
            UUID.fromString("01936e10-0001-7000-8000-000000000001"),
            org.id(), ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );

        ResourceType type = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            manager,
            new CreateResourceTypeCommand("LAB_CONC", "Lab Concurrencia", "Prueba PRU-09 cap=5", ResourceNature.SPACE),
            "req-race5-type",
            FIXED_CLOCK
        ).data();
        CatalogResource sharedLab = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(type.id(), "LAB-5", "Lab 5 Plazas", "Planta 2", 5, false, false, null),
            "req-race5-res",
            FIXED_CLOCK
        ).data();

        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            manager,
            sharedLab.id(),
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(15, 0), null, null)),
            "req-race5-sched",
            FIXED_CLOCK
        );

        Instant slotStart = Instant.parse("2026-11-30T10:00:00Z");
        Instant slotEnd = Instant.parse("2026-11-30T11:00:00Z");

        int threadCount = 20;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>(threadCount);

        try (ExecutorService pool = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    ActorContext client = new ActorContext(
                        UUID.fromString(String.format("01936e20-%04x-7000-8000-000000000001", idx + 1)),
                        org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                    String reqId = "req-race5-" + idx;
                    ready.countDown();
                    startGate.await();
                    try {
                        ResponseWrapper<Reservation> ok = A.appReservations().createReservation(
                            client,
                            new CreateReservationCommand(sharedLab.id(), slotStart, slotEnd, 1, null),
                            orgContext,
                            reqId,
                            FIXED_CLOCK
                        );
                        GatewayResponse<Reservation> gwOk = app.resourcehub.gateway.api.A.edgeGateway()
                            .handleResponse(
                                new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations",
                                    "POST", Map.of("X-Request-Id", reqId), null),
                                201,
                                ok
                            );
                        assertThat(gwOk.body().data().status()).isEqualTo(ReservationStatus.CONFIRMED);
                        return gwOk.httpStatus();
                    } catch (ReservationsBusinessException ex) {
                        GatewayResponse<Void> gwErr = app.resourcehub.gateway.api.A.edgeGateway()
                            .handleInternalProblem(
                                new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations",
                                    "POST", Map.of("X-Request-Id", reqId), null),
                                A.appReservations().toInternalProblem(ex, "/api/v1/app/reservations", reqId)
                            );
                        assertThat(gwErr.body().code()).isEqualTo(400502);
                        return gwErr.httpStatus();
                    }
                }));
            }

            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();

            int created201 = 0;
            int capacity409 = 0;
            for (Future<Integer> future : futures) {
                int status = future.get(30, TimeUnit.SECONDS);
                if (status == 201) {
                    created201++;
                } else if (status == 409) {
                    capacity409++;
                } else {
                    throw new AssertionError("Unexpected HTTP status during capacity concurrency race: " + status);
                }
            }
            assertThat(created201).isEqualTo(5);
            assertThat(capacity409).isEqualTo(15);
        }

        assertThat(R.reservations().findMaxCommittedFutureUnits(sharedLab.id(), slotStart.minusSeconds(60)))
            .isEqualTo(5);
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COALESCE(SUM(requested_units), 0) FROM reservations.reservation_line "
                     + "WHERE resource_id = ? AND status = 'ACTIVE'"
             )) {
            ps.setObject(1, sharedLab.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isEqualTo(5);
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
