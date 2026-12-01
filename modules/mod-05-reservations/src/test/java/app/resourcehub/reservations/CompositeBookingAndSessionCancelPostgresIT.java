package app.resourcehub.reservations;

import app.resourcehub.access.business.structs.AuthTokenBundle;
import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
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
import app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.ProfessionalSessionCancelResult;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.SessionCancelledNotification;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.api.structs.ErrorDetail;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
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
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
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

@DisplayName("TT-029 & TT-030 [PRU-03..07/09] — Reserva Compuesta 1..n y Cancelacion Cascada Sesion en PG 16.6")
class CompositeBookingAndSessionCancelPostgresIT {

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

    private static final List<SessionCancelledNotification> EMITTED_NOTIFICATIONS =
        Collections.synchronizedList(new ArrayList<>());

    private static DataSource dbaApiDataSource;

    @BeforeAll
    static void startPostgresAndWireModules() throws SQLException {
        POSTGRES.start();
        provisionRoles(POSTGRES);
        migrateAllSchemas(POSTGRES);
        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        EMITTED_NOTIFICATIONS.clear();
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
    @DisplayName("CU-RES-006, AC-012, CU-RES-003 A1 y AC-022 end-to-end en PostgreSQL 16.6")
    void shouldEnforceCompositeAtomicBookingsCrossLocksAndProfessionalCascadeCancel() throws Exception {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(
            org.id(),
            org.slug(),
            org.initialTimeZoneId()
        );

        // 1. Seed AD + MG + 2 Profesionales (EM1, EM2) + 2 Clientes (U1, U2)
        app.resourcehub.access.business.B.users().createConsoleUser(
            org.id(),
            new CreateConsoleUserCommand(
                UserRole.AD,
                "admin.tt029@demo.test",
                "Admin Principal",
                "+34 600000201",
                "AdminPass2026!".toCharArray(),
                null
            )
        );
        ActorContext adminActor = loginConsoleActor(org.id(), "admin.tt029@demo.test", "AdminPass2026!");

        createConsoleUser(adminActor, UserRole.MG, "mg.tt029@demo.test", "Gestor Central", "ManagerPass2026!");
        ActorContext managerActor = loginConsoleActor(org.id(), "mg.tt029@demo.test", "ManagerPass2026!");

        UserManagement em1 = createConsoleUser(
            adminActor, UserRole.EM, "pro1.tt029@demo.test", "Dra. Sofia Uno", "EmpPass2026!"
        );
        UserManagement em2 = createConsoleUser(
            adminActor, UserRole.EM, "pro2.tt029@demo.test", "Dr. Marcos Dos", "EmpPass2026!"
        );
        UserManagement u1 = createConsoleUser(
            adminActor, UserRole.US, "u1.tt029@demo.test", "Cliente Uno", "ClientPass2026!"
        );
        UserManagement u2 = createConsoleUser(
            adminActor, UserRole.US, "u2.tt029@demo.test", "Cliente Dos", "ClientPass2026!"
        );

        ActorContext u1ClientActor = loginAppActor(org.id(), "u1.tt029@demo.test", "ClientPass2026!");
        ActorContext u2ClientActor = loginAppActor(org.id(), "u2.tt029@demo.test", "ClientPass2026!");
        ActorContext em1ClientActor = loginAppActor(org.id(), "pro1.tt029@demo.test", "EmpPass2026!");

        // 2. Recursos SPACE, EQUIPMENT y PERSON (vinculados a EM1 y EM2) + agenda lunes 08:00..20:00
        ResourceType spaceType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            managerActor,
            new CreateResourceTypeCommand("SALA_C29", "Salas Compuestas", "TT-030", ResourceNature.SPACE),
            "req-rt-space",
            FIXED_CLOCK
        ).data();
        ResourceType equipType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            managerActor,
            new CreateResourceTypeCommand("EQUIP_C29", "Equipos Medicos", "TT-030", ResourceNature.EQUIPMENT),
            "req-rt-equip",
            FIXED_CLOCK
        ).data();
        ResourceType personType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            managerActor,
            new CreateResourceTypeCommand("PRO_C29", "Especialistas", "TT-029", ResourceNature.PERSON),
            "req-rt-person",
            FIXED_CLOCK
        ).data();

        CatalogResource space = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(spaceType.id(), "SALA-29", "Sala 29", "Espacio", 1, false, false, null),
            "req-r-space",
            FIXED_CLOCK
        ).data();
        CatalogResource equip = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(equipType.id(), "ECO-29", "Ecografo 29", "Equipo", 1, false, false, null),
            "req-r-equip",
            FIXED_CLOCK
        ).data();
        CatalogResource pro1Res = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(
                personType.id(), "PRO-1", "Dra. Sofia", "Profesional 1", 1, false, false, em1.id()
            ),
            "req-r-pro1",
            FIXED_CLOCK
        ).data();
        CatalogResource pro2Res = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            managerActor,
            new CreateResourceCommand(
                personType.id(), "PRO-2", "Dr. Marcos", "Profesional 2", 1, false, false, em2.id()
            ),
            "req-r-pro2",
            FIXED_CLOCK
        ).data();

        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminActor, em1.id(), new PatchConsoleUserCommand(null, null, pro1Res.id(), false),
            "req-link-em1", FIXED_CLOCK
        );
        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminActor, em2.id(), new PatchConsoleUserCommand(null, null, pro2Res.id(), false),
            "req-link-em2", FIXED_CLOCK
        );
        ActorContext pro1WorkspaceActor = loginWorkspaceActor(org.id(), "pro1.tt029@demo.test", "EmpPass2026!");
        ActorContext pro2WorkspaceActor = loginWorkspaceActor(org.id(), "pro2.tt029@demo.test", "EmpPass2026!");

        List<WeeklyScheduleEntry> monday = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)
        );
        for (UUID resId : List.of(space.id(), equip.id(), pro1Res.id(), pro2Res.id())) {
            app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
                managerActor, resId, monday, "req-sched-" + resId, FIXED_CLOCK
            );
        }

        Instant t09 = Instant.parse("2026-11-30T09:00:00Z");
        Instant t10 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t11 = Instant.parse("2026-11-30T11:00:00Z");
        Instant t12 = Instant.parse("2026-11-30T12:00:00Z");
        Instant t14 = Instant.parse("2026-11-30T14:00:00Z");
        Instant t15 = Instant.parse("2026-11-30T15:00:00Z");
        Instant t18 = Instant.parse("2026-11-30T18:00:00Z");
        Instant t19 = Instant.parse("2026-11-30T19:00:00Z");

        // 3. TT-030 (CU-RES-006): creacion compuesta de 3 lineas heterogeneas y modificacion 3 -> 2 -> 3 sin DELETE
        ResponseWrapper<Reservation> composite = A.consoleReservations().createReservation(
            managerActor,
            new CreateReservationCommand(
                List.of(
                    new ReservationLineRequest(space.id(), t09, t10, 1),
                    new ReservationLineRequest(equip.id(), t09, t10, 1),
                    new ReservationLineRequest(pro1Res.id(), t09, t10, 1)
                ),
                u1.id()
            ),
            orgContext,
            "req-comp-create-ok",
            FIXED_CLOCK
        );
        assertThat(composite.code()).isZero();
        assertThat(composite.data().lines()).hasSize(3);

        ResponseWrapper<Reservation> reduced = A.consoleReservations().modifyReservation(
            managerActor,
            composite.data().id(),
            new ModifyReservationCommand(
                List.of(
                    new ReservationLineRequest(space.id(), t11, t12, 1),
                    new ReservationLineRequest(equip.id(), t11, t12, 1)
                )
            ),
            orgContext,
            "req-comp-mod-reduce",
            FIXED_CLOCK
        );
        assertThat(reduced.data().lines()).hasSize(2);
        ResponseWrapper<Reservation> expanded = A.consoleReservations().modifyReservation(
            managerActor,
            composite.data().id(),
            new ModifyReservationCommand(
                List.of(
                    new ReservationLineRequest(space.id(), t11, t12, 1),
                    new ReservationLineRequest(equip.id(), t11, t12, 1),
                    new ReservationLineRequest(pro1Res.id(), t11, t12, 1)
                )
            ),
            orgContext,
            "req-comp-mod-expand",
            FIXED_CLOCK
        );
        assertThat(expanded.data().lines()).hasSize(3);

        // 4. TT-030 (AC-012 + PRU-04): fallo en lines[2] aborta toda la reserva compuesta y reporta field="lines[2]"
        A.appReservations().createReservation(
            u2ClientActor,
            new CreateReservationCommand(equip.id(), t10, t11, 1, null),
            orgContext,
            "req-equip-taken-t10",
            FIXED_CLOCK
        );
        int reservationsBeforeAbort = countReservations();
        ReservationsBusinessException abortEx = catchThrowableOfType(
            ReservationsBusinessException.class,
            () -> A.consoleReservations().createReservation(
                managerActor,
                new CreateReservationCommand(
                    List.of(
                        new ReservationLineRequest(space.id(), t10, t11, 1),
                        new ReservationLineRequest(pro1Res.id(), t10, t11, 1),
                        new ReservationLineRequest(equip.id(), t10, t11, 1)
                    ),
                    u1.id()
                ),
                orgContext,
                "req-comp-abort-t10",
                FIXED_CLOCK
            )
        );
        assertThat(abortEx).isNotNull();
        GatewayResponse<Void> gwCompositeFail = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(
                DEMO_HOST,
                "/api/v1/console/reservations",
                "POST",
                Map.of("X-Request-Id", "req-comp-abort-t10"),
                null
            ),
            A.consoleReservations().toInternalProblem(abortEx, "/api/v1/console/reservations", "req-comp-abort-t10")
        );
        assertThat(gwCompositeFail.httpStatus()).isEqualTo(409);
        assertThat(gwCompositeFail.body().code()).isEqualTo(400501);
        assertThat(gwCompositeFail.body().errors())
            .extracting(ErrorDetail::field)
            .containsExactly("lines[2]");
        assertThat(countReservations()).isEqualTo(reservationsBeforeAbort);
        assertAuditOutcome("req-comp-abort-t10", "REJECTED");

        // 5. TT-030 (PRU-09): concurrencia cruzada inversa [space, equip] vs [equip, space] sin deadlocks (0 40P01)
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch startGate = new CountDownLatch(1);
        AtomicInteger crossSuccess = new AtomicInteger();
        AtomicInteger crossConflict = new AtomicInteger();
        AtomicInteger crossOtherError = new AtomicInteger();
        Future<?> f1 = pool.submit(() -> {
            awaitGate(startGate);
            try {
                A.appReservations().createReservation(
                    em1ClientActor,
                    new CreateReservationCommand(
                        List.of(
                            new ReservationLineRequest(space.id(), t14, t15, 1),
                            new ReservationLineRequest(equip.id(), t14, t15, 1)
                        ),
                        null
                    ),
                    orgContext,
                    "req-cross-1",
                    FIXED_CLOCK
                );
                crossSuccess.incrementAndGet();
            } catch (ReservationsBusinessException ex) {
                if (ex.getErrorCode() == ErrorCode.BOOKING_CONFLICT) {
                    crossConflict.incrementAndGet();
                } else {
                    crossOtherError.incrementAndGet();
                }
            }
        });
        Future<?> f2 = pool.submit(() -> {
            awaitGate(startGate);
            try {
                A.consoleReservations().createReservation(
                    managerActor,
                    new CreateReservationCommand(
                        List.of(
                            new ReservationLineRequest(equip.id(), t14, t15, 1),
                            new ReservationLineRequest(space.id(), t14, t15, 1)
                        ),
                        u1.id()
                    ),
                    orgContext,
                    "req-cross-2",
                    FIXED_CLOCK
                );
                crossSuccess.incrementAndGet();
            } catch (ReservationsBusinessException ex) {
                if (ex.getErrorCode() == ErrorCode.BOOKING_CONFLICT) {
                    crossConflict.incrementAndGet();
                } else {
                    crossOtherError.incrementAndGet();
                }
            }
        });
        startGate.countDown();
        f1.get();
        f2.get();
        pool.shutdown();
        assertThat(crossSuccess.get()).isEqualTo(1);
        assertThat(crossConflict.get()).isEqualTo(1);
        assertThat(crossOtherError.get()).isZero();

        // 6. TT-029 (CU-RES-003 A1, AC-021, AC-022): sesion [18:00, 19:00) de EM1 con compuesta U1 y simple U2
        Instant t1830 = Instant.parse("2026-11-30T18:30:00Z");
        Reservation u1CompositeSession = A.consoleReservations().createReservation(
            managerActor,
            new CreateReservationCommand(
                List.of(
                    new ReservationLineRequest(pro1Res.id(), t18, t1830, 1),
                    new ReservationLineRequest(space.id(), t18, t19, 1)
                ),
                u1.id()
            ),
            orgContext,
            "req-sess-u1",
            FIXED_CLOCK
        ).data();
        Reservation u2SimpleSession = A.appReservations().createReservation(
            u2ClientActor,
            new CreateReservationCommand(pro1Res.id(), t1830, t19, 1, null),
            orgContext,
            "req-sess-u2",
            FIXED_CLOCK
        ).data();

        // AC-021 / PRU-07: EM2 en AMB-02 no puede cancelar sesion de EM1 (403 / 200004); US -> SCOPE_VIOLATION (200003)
        assertWorkspaceProblem(
            () -> app.resourcehub.reservations.api.A.workspaceAgenda().cancelSession(
                pro2WorkspaceActor,
                new CancelProfessionalSessionCommand(pro1Res.id(), t18, t19, "Ajeno"),
                "req-pro2-forbidden",
                FIXED_CLOCK
            ),
            "/api/v1/workspace/sessions/cancel",
            "req-pro2-forbidden",
            403,
            200004
        );
        assertWorkspaceProblem(
            () -> app.resourcehub.reservations.api.A.workspaceAgenda().cancelSession(
                u1ClientActor,
                new CancelProfessionalSessionCommand(pro1Res.id(), t18, t19, "Client"),
                "req-client-scope-viol",
                FIXED_CLOCK
            ),
            "/api/v1/workspace/sessions/cancel",
            "req-client-scope-viol",
            403,
            200003
        );
        assertAuditOutcome("req-pro2-forbidden", "REJECTED");

        // EM1 cancela su propia sesion [18:00, 19:00): cascada total + liberacion GiST + trazabilidad + 2 notificaciones
        EMITTED_NOTIFICATIONS.clear();
        ResponseWrapper<ProfessionalSessionCancelResult> cancelResult =
            app.resourcehub.reservations.api.A.workspaceAgenda().cancelSession(
                pro1WorkspaceActor,
                new CancelProfessionalSessionCommand(pro1Res.id(), t18, t19, "Urgencia medica"),
                "req-pro1-cancel-session",
                FIXED_CLOCK
            );
        assertThat(cancelResult.code()).isZero();
        assertThat(cancelResult.data().cancelledReservationsCount()).isEqualTo(2);
        assertThat(cancelResult.data().cancelledReservationIds())
            .containsExactlyInAnyOrder(u1CompositeSession.id(), u2SimpleSession.id());
        assertThat(cancelResult.data().affectedHolderUserIds()).containsExactlyInAnyOrder(u1.id(), u2.id());
        assertThat(cancelResult.data().notificationsEmitted()).isEqualTo(2);
        assertThat(EMITTED_NOTIFICATIONS).hasSize(2);

        // Ambas reservas quedan CANCELLED con cancellation_source=PROFESSIONAL_SESSION y todas sus lineas RELEASED
        assertReservationCancelledBySession(u1CompositeSession.id(), 2);
        assertReservationCancelledBySession(u2SimpleSession.id(), 1);
        assertAuditOutcome("req-pro1-cancel-session", "ACCEPTED");

        // Hueco de SALA-29 en [18:00, 19:00) quedo libre y vuelve a ser reservable
        Reservation rebookedSpace = A.appReservations().createReservation(
            em1ClientActor,
            new CreateReservationCommand(space.id(), t18, t19, 1, null),
            orgContext,
            "req-rebook-released-space",
            FIXED_CLOCK
        ).data();
        assertThat(rebookedSpace.status()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    private static void assertWorkspaceProblem(
        Runnable action,
        String path,
        String requestId,
        int expectedHttp,
        int expectedCode
    ) {
        ReservationsBusinessException ex = catchThrowableOfType(ReservationsBusinessException.class, action::run);
        assertThat(ex).isNotNull();
        GatewayResponse<Void> gw = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, path, "POST", Map.of("X-Request-Id", requestId), null),
            A.workspaceAgenda().toInternalProblem(ex, path, requestId)
        );
        assertThat(gw.httpStatus()).isEqualTo(expectedHttp);
        assertThat(gw.body().code()).isEqualTo(expectedCode);
    }

    private static int countReservations() throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             Statement stmt = conn.createStatement();
             ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM reservations.reservation")) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static void assertAuditOutcome(String correlationId, String expectedOutcome) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement stmt = conn.prepareStatement(
                 "SELECT outcome FROM traceability.audit_log WHERE correlation_id = ? LIMIT 1"
             )) {
            stmt.setString(1, correlationId);
            try (ResultSet rs = stmt.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("outcome")).isEqualTo(expectedOutcome);
            }
        }
    }

    private static void assertReservationCancelledBySession(UUID reservationId, int expectedLineCount)
            throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection()) {
            try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT status, cancellation_source FROM reservations.reservation WHERE id = ?"
            )) {
                stmt.setObject(1, reservationId);
                try (ResultSet rs = stmt.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("CANCELLED");
                    assertThat(rs.getString("cancellation_source")).isEqualTo("PROFESSIONAL_SESSION");
                }
            }
            try (PreparedStatement stmt = conn.prepareStatement(
                "SELECT COUNT(*) FROM reservations.reservation_line WHERE reservation_id = ? AND status = 'RELEASED'"
            )) {
                stmt.setObject(1, reservationId);
                try (ResultSet rs = stmt.executeQuery()) {
                    rs.next();
                    assertThat(rs.getInt(1)).isEqualTo(expectedLineCount);
                }
            }
        }
    }

    private static void awaitGate(CountDownLatch latch) {
        try {
            latch.await();
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(ex);
        }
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
            new CreateConsoleUserCommand(role, userAddress, personLabel, "+34 600000299", secret.toCharArray(), null),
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

    private static ActorContext loginWorkspaceActor(UUID orgId, String address, String secret) {
        AuthTokenBundle tokens = app.resourcehub.access.api.A.workspaceAuth().login(
            new LocalAuthCommand(orgId, address, secret.toCharArray()),
            "req-login-ws",
            FIXED_CLOCK
        ).data();
        return app.resourcehub.access.business.B.auth().validateToken(tokens.accessToken());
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
            },
            EMITTED_NOTIFICATIONS::add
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
