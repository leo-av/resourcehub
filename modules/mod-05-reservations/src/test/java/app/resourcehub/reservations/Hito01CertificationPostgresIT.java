package app.resourcehub.reservations;

import app.resourcehub.access.business.structs.AuthTokenBundle;
import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.PatchConsoleUserCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.access.business.structs.UserSummary;
import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.ErrorCatalogEntry;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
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
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.traceability.business.structs.AuditActorSummary;
import app.resourcehub.traceability.business.structs.AuditLogEntry;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.ReservationHistoryEntry;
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

@DisplayName("TT-031 [HITO-01 / PRU-03..09] — Certificacion Integral Multi-Actor MVP-0..MVP-2 en PostgreSQL 16.6")
class Hito01CertificationPostgresIT {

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
    static void startPostgresAndWireAllModules() throws SQLException {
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
    @DisplayName("HITO-01 E2E: Certifica AC-003..010, AC-012 (compuestas), AC-021, AC-022 y PRU-03..09 en PG 16+")
    void shouldCertifyEndToEndShortTermNucleusInRealPostgres() throws Exception {
        EMITTED_NOTIFICATIONS.clear();

        // 1. PRU-03 / PRU-04: Catálogo 1:1 FFMMCC y protección de perímetro en COMP-GW
        GatewayResponse<List<ErrorCatalogEntry>> catalogResp = app.resourcehub.gateway.api.A.edgeGateway()
            .handleErrorCatalogEndpoint(new GatewayRequest(
                "platform.resourcehub.app",
                "/api/v1/error-catalog",
                "GET",
                Map.of("X-Request-Id", "hito01-cat-req"),
                null
            ));
        assertThat(catalogResp.httpStatus()).isEqualTo(200);
        assertThat(catalogResp.body().code()).isZero();
        assertThat(catalogResp.body().data()).hasSize(ErrorCode.values().length);

        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgCtx = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        GatewayResponse<Void> platformBlockedOnTenant = app.resourcehub.gateway.api.A.edgeGateway()
            .enforcePerimeter(new GatewayRequest(
                DEMO_HOST,
                "/api/v1/organizations",
                "GET",
                Map.of("X-Request-Id", "invalid id with spaces!"),
                null
            ), org.id()).orElseThrow();
        assertThat(platformBlockedOnTenant.httpStatus()).isEqualTo(404);
        assertThat(platformBlockedOnTenant.body().code()).isEqualTo(300001);
        assertThat(platformBlockedOnTenant.requestId()).isNotEqualTo("invalid id with spaces!");

        // 2. Bootstrap AD + creación de MG, EM1, EM2, US1, US2 y 5 naturalezas de recurso
        UUID bootstrapAdminId = seedBootstrapAdmin(org.id(), "ad-hito01@resourcehub.test", "AdHito01!pass");
        ActorContext adminConsole = loginConsoleActor(org.id(), "ad-hito01@resourcehub.test", "AdHito01!pass");

        UserManagement mg = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminConsole,
            new CreateConsoleUserCommand(
                UserRole.MG, "mg@hito01.test", "Marta Gestora", "+34600111001", "MgPass01!".toCharArray(), null
            ),
            "hito01-u-mg",
            FIXED_CLOCK
        ).data();
        UserManagement us1 = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminConsole,
            new CreateConsoleUserCommand(
                UserRole.US, "us1@hito01.test", "Carlos Cliente", "+34600111002", "UsPass01!".toCharArray(), null
            ),
            "hito01-u-us1",
            FIXED_CLOCK
        ).data();
        UserManagement us2 = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminConsole,
            new CreateConsoleUserCommand(
                UserRole.US, "us2@hito01.test", "Laura Titular", "+34600111003", "UsPass02!".toCharArray(), null
            ),
            "hito01-u-us2",
            FIXED_CLOCK
        ).data();
        UserManagement em1 = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminConsole,
            new CreateConsoleUserCommand(
                UserRole.EM, "em1@hito01.test", "Fisio Uno", "+34600111004", "EmPass01!".toCharArray(), null
            ),
            "hito01-u-em1",
            FIXED_CLOCK
        ).data();
        UserManagement em2 = app.resourcehub.access.api.A.consoleUsers().createUser(
            adminConsole,
            new CreateConsoleUserCommand(
                UserRole.EM, "em2@hito01.test", "Fisio Dos", "+34600111005", "EmPass02!".toCharArray(), null
            ),
            "hito01-u-em2",
            FIXED_CLOCK
        ).data();
        assertThat(bootstrapAdminId).isNotNull();

        ResourceType typeSpace = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminConsole,
            new CreateResourceTypeCommand("SPACE_H1", "Cabina", null, ResourceNature.SPACE),
            "hito01-rt-sp",
            FIXED_CLOCK
        ).data();
        ResourceType typeEquip = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminConsole,
            new CreateResourceTypeCommand("EQUIP_H1", "Equipo", null, ResourceNature.EQUIPMENT),
            "hito01-rt-eq",
            FIXED_CLOCK
        ).data();
        ResourceType typePerson = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminConsole,
            new CreateResourceTypeCommand("PERS_H1", "Profesional", null, ResourceNature.PERSON),
            "hito01-rt-pe",
            FIXED_CLOCK
        ).data();
        ResourceType typeGen = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminConsole,
            new CreateResourceTypeCommand("GEN_H1", "Objeto Generico", null, ResourceNature.GENERIC_OBJECT),
            "hito01-rt-ge",
            FIXED_CLOCK
        ).data();
        ResourceType typeCustom = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            adminConsole,
            new CreateResourceTypeCommand("CUST_H1", "Recurso Custom", null, ResourceNature.CUSTOM),
            "hito01-rt-cu",
            FIXED_CLOCK
        ).data();

        CatalogResource spaceRes = createResource(adminConsole, typeSpace.id(), "SP-H1", "Cabina H1", null);
        CatalogResource equipRes = createResource(adminConsole, typeEquip.id(), "EQ-H1", "Camilla H1", null);
        CatalogResource p1Res = createResource(adminConsole, typePerson.id(), "PE-H1-1", "Fisio Uno", em1.id());
        CatalogResource p2Res = createResource(adminConsole, typePerson.id(), "PE-H1-2", "Fisio Dos", em2.id());
        CatalogResource pMgRes = createResource(adminConsole, typePerson.id(), "PE-H1-MG", "Gestora Fisio", mg.id());
        CatalogResource genRes = createResource(adminConsole, typeGen.id(), "GN-H1", "Taquilla H1", null);
        CatalogResource custRes = createResource(adminConsole, typeCustom.id(), "CS-H1", "Sala Custom H1", null);

        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminConsole,
            em1.id(),
            new PatchConsoleUserCommand(null, null, p1Res.id(), false),
            "hito01-link-em1",
            FIXED_CLOCK
        );
        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminConsole,
            em2.id(),
            new PatchConsoleUserCommand(null, null, p2Res.id(), false),
            "hito01-link-em2",
            FIXED_CLOCK
        );
        app.resourcehub.access.api.A.consoleUsers().patchUser(
            adminConsole,
            mg.id(),
            new PatchConsoleUserCommand(null, null, pMgRes.id(), false),
            "hito01-link-mg-opt",
            FIXED_CLOCK
        );

        List<WeeklyScheduleEntry> monday = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)
        );
        for (UUID rid : List.of(spaceRes.id(), equipRes.id(), p1Res.id(), p2Res.id(), genRes.id(), custRes.id())) {
            app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
                adminConsole, rid, monday, "hito01-sch-" + rid, FIXED_CLOCK
            );
        }

        ActorContext us1App = loginAppActor(org.id(), "us1@hito01.test", "UsPass01!");
        ActorContext mgApp = loginAppActor(org.id(), "mg@hito01.test", "MgPass01!");
        ActorContext mgConsole = loginConsoleActor(org.id(), "mg@hito01.test", "MgPass01!");
        ActorContext em1Ws = loginWorkspaceActor(org.id(), "em1@hito01.test", "EmPass01!");
        ActorContext em2Ws = loginWorkspaceActor(org.id(), "em2@hito01.test", "EmPass02!");

        // PRU-SEG-03: Token AMB-01 rechazado en /console/** y /workspace/**
        GatewayResponse<Void> scopeReject = app.resourcehub.gateway.api.A.edgeGateway().enforcePerimeter(
            new GatewayRequest(DEMO_HOST, "/api/v1/workspace/sessions/cancel", "POST",
                Map.of("X-Request-Id", "hito01-scope-cross"), null),
            us1App,
            org.id()
        ).orElseThrow();
        assertThat(scopeReject.httpStatus()).isEqualTo(403);
        assertThat(scopeReject.body().code()).isEqualTo(200003);

        // AC-003 & AC-004: Reserva [10:00,11:00) OK, solape [10:30,11:30) 409/400501, adyacente [11:00,12:00) OK
        Instant t10 = Instant.parse("2026-11-30T10:00:00Z");
        Instant t1030 = Instant.parse("2026-11-30T10:30:00Z");
        Instant t11 = Instant.parse("2026-11-30T11:00:00Z");
        Instant t1130 = Instant.parse("2026-11-30T11:30:00Z");
        Instant t12 = Instant.parse("2026-11-30T12:00:00Z");

        Reservation rEq10 = A.appReservations().createReservation(
            us1App,
            new CreateReservationCommand(equipRes.id(), t10, t11, 1, null),
            orgCtx,
            "hito01-ac003-ok",
            FIXED_CLOCK
        ).data();
        assertThat(rEq10.status()).isEqualTo(ReservationStatus.CONFIRMED);

        ReservationsBusinessException overlapEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                us1App,
                new CreateReservationCommand(equipRes.id(), t1030, t1130, 1, null),
                orgCtx,
                "hito01-ac003-ko",
                FIXED_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(overlapEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
        GatewayResponse<Void> overlapGw = translateThroughGateway(
            "/api/v1/app/reservations", "hito01-ac003-ko", A.appReservations().toInternalProblem(
                overlapEx, "/api/v1/app/reservations", "hito01-ac003-ko"
            )
        );
        assertThat(overlapGw.httpStatus()).isEqualTo(409);
        assertThat(overlapGw.body().code()).isEqualTo(400501);

        Reservation rEq11 = A.appReservations().createReservation(
            us1App,
            new CreateReservationCommand(equipRes.id(), t11, t12, 1, null),
            orgCtx,
            "hito01-ac004-adj",
            FIXED_CLOCK
        ).data();
        assertThat(rEq11.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // AC-007: Bloqueo temporal [14:00,16:00) rechaza con 422 / 500403
        Instant t14 = Instant.parse("2026-11-30T14:00:00Z");
        Instant t1430 = Instant.parse("2026-11-30T14:30:00Z");
        Instant t1530 = Instant.parse("2026-11-30T15:30:00Z");
        Instant t16 = Instant.parse("2026-11-30T16:00:00Z");
        app.resourcehub.availability.api.A.consoleAvailability().createBlock(
            mgConsole,
            genRes.id(),
            new CreateTemporalBlockCommand(BlockOrigin.MAINTENANCE, t14, t16, false, null, "Limpieza"),
            "hito01-blk-gen",
            FIXED_CLOCK
        );
        ReservationsBusinessException blkEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                us1App,
                new CreateReservationCommand(genRes.id(), t1430, t1530, 1, null),
                orgCtx,
                "hito01-ac007-ko",
                FIXED_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(translateThroughGateway(
            "/api/v1/app/reservations", "hito01-ac007-ko",
            A.appReservations().toInternalProblem(blkEx, "/api/v1/app/reservations", "hito01-ac007-ko")
        ).body().code()).isEqualTo(500403);

        // AC-008 & AC-021 (Gimnasio): MG en AMB-01 no puede reservar para US2; EM2 no puede cancelar a EM1
        ReservationsBusinessException mgAppDenied = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                mgApp,
                new CreateReservationCommand(equipRes.id(), t14, t1430, 1, us2.id()),
                orgCtx,
                "hito01-ac021-mgapp",
                FIXED_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(mgAppDenied.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        ReservationsBusinessException em2Denied = catchThrowableOfType(
            () -> A.workspaceAgenda().cancelSession(
                em2Ws,
                new CancelProfessionalSessionCommand(p1Res.id(), t14, t16, "Intento ajeno"),
                "hito01-ac021-em2",
                FIXED_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(em2Denied.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        // AC-010 & AC-012 (Compuesta): fallo en linea 2 -> rollback total + lines[2] en COMP-GW
        ReservationsBusinessException compFail = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                us1App,
                new CreateReservationCommand(
                    List.of(
                        new ReservationLineRequest(custRes.id(), t14, t1430, 1),
                        new ReservationLineRequest(equipRes.id(), t14, t1430, 1),
                        new ReservationLineRequest(spaceRes.id(), t14, t1430, 1)
                    ),
                    null
                ),
                orgCtx,
                "hito01-ac012-fail",
                FIXED_CLOCK
            ),
            ReservationsBusinessException.class
        );
        GatewayResponse<Void> compFailGw = translateThroughGateway(
            "/api/v1/app/reservations",
            "hito01-ac012-fail",
            A.appReservations().toInternalProblem(compFail, "/api/v1/app/reservations", "hito01-ac012-fail")
        );
        assertThat(compFailGw.body().code()).isEqualTo(200004);
        assertThat(compFailGw.body().errors()).extracting(ErrorDetail::field).containsExactly("lines[2]");
        assertThat(countActiveLinesBetween(spaceRes.id(), t14, t1430)).isZero();
        assertThat(countActiveLinesBetween(custRes.id(), t14, t1430)).isZero();

        // AC-012 + AC-022: MG crea reserva asistida compuesta (3 lineas) para US2; EM1 cancela sesion en cascada
        Reservation assistedComposite = A.consoleReservations().createReservation(
            mgConsole,
            new CreateReservationCommand(
                List.of(
                    new ReservationLineRequest(spaceRes.id(), t14, t16, 1),
                    new ReservationLineRequest(equipRes.id(), t14, t16, 1),
                    new ReservationLineRequest(p1Res.id(), t14, t16, 1)
                ),
                us2.id()
            ),
            orgCtx,
            "hito01-assisted-comp",
            FIXED_CLOCK
        ).data();
        assertThat(assistedComposite.lines()).hasSize(3);
        assertThat(assistedComposite.requesterId()).isEqualTo(mg.id());
        assertThat(assistedComposite.holderId()).isEqualTo(us2.id());

        ProfessionalSessionCancelResult cascade = A.workspaceAgenda().cancelSession(
            em1Ws,
            new CancelProfessionalSessionCommand(p1Res.id(), t14, t16, "Baja medica"),
            "hito01-ac022-cascade",
            FIXED_CLOCK
        ).data();
        assertThat(cascade.cancelledReservationIds()).contains(assistedComposite.id());
        assertThat(cascade.affectedHolderUserIds()).contains(us2.id());
        assertThat(EMITTED_NOTIFICATIONS).isNotEmpty();
        assertThat(countActiveLinesBetween(spaceRes.id(), t14, t16)).isZero();
        assertThat(countActiveLinesBetween(equipRes.id(), t14, t16)).isZero();
        assertThat(countActiveLinesBetween(p1Res.id(), t14, t16)).isZero();

        // Slot previamente en reserva compuesta ahora libre tras cascada
        Reservation postCascadeSpace = A.consoleReservations().createReservation(
            mgConsole,
            new CreateReservationCommand(spaceRes.id(), t14, t1530, 1, us2.id()),
            orgCtx,
            "hito01-post-cascade",
            FIXED_CLOCK
        ).data();
        assertThat(postCascadeSpace.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // AC-009 & ADR-015: Historico y Auditoria completos (ACCEPTED y REJECTED) sin fugas PII
        ResponseWrapper<List<ReservationHistoryEntry>> histResp = app.resourcehub.traceability.api.A.appHistory()
            .getReservationHistory(us1App, rEq10.id(), "hito01-hist", FIXED_CLOCK);
        assertThat(histResp.code()).isZero();
        assertThat(histResp.data()).isNotEmpty();

        ResponseWrapper<PageResponse<AuditLogEntry>> auditResp = app.resourcehub.traceability.api.A.consoleAudit()
            .listAuditLogs(mgConsole, null, null, null, null, null, null, 1, 50, "hito01-aud", FIXED_CLOCK);
        assertThat(auditResp.data().items())
            .extracting(AuditLogEntry::outcome)
            .contains(AuditOutcome.ACCEPTED, AuditOutcome.REJECTED);
        assertZeroPiiOutsideAccessSchema(List.of("us1@hito01.test", "us2@hito01.test", "em1@hito01.test"));

        // PRU-09 / AC-005: Concurrencia cruzada [CUSTOM, EQUIPMENT] vs [EQUIPMENT, CUSTOM] sin deadlocks
        Instant t18 = Instant.parse("2026-11-30T18:00:00Z");
        Instant t19 = Instant.parse("2026-11-30T19:00:00Z");
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        AtomicInteger wins = new AtomicInteger();
        AtomicInteger conflicts = new AtomicInteger();

        Future<?> f1 = pool.submit(() -> {
            ready.countDown();
            go.await();
            try {
                A.appReservations().createReservation(
                    us1App,
                    new CreateReservationCommand(
                        List.of(
                            new ReservationLineRequest(custRes.id(), t18, t19, 1),
                            new ReservationLineRequest(equipRes.id(), t18, t19, 1)
                        ),
                        null
                    ),
                    orgCtx,
                    "hito01-race-1",
                    FIXED_CLOCK
                );
                wins.incrementAndGet();
            } catch (ReservationsBusinessException ex) {
                if (ex.getErrorCode() == ErrorCode.BOOKING_CONFLICT) {
                    conflicts.incrementAndGet();
                }
            }
            return null;
        });

        Future<?> f2 = pool.submit(() -> {
            ready.countDown();
            go.await();
            try {
                A.consoleReservations().createReservation(
                    mgConsole,
                    new CreateReservationCommand(
                        List.of(
                            new ReservationLineRequest(equipRes.id(), t18, t19, 1),
                            new ReservationLineRequest(custRes.id(), t18, t19, 1)
                        ),
                        us2.id()
                    ),
                    orgCtx,
                    "hito01-race-2",
                    FIXED_CLOCK
                );
                wins.incrementAndGet();
            } catch (ReservationsBusinessException ex) {
                if (ex.getErrorCode() == ErrorCode.BOOKING_CONFLICT) {
                    conflicts.incrementAndGet();
                }
            }
            return null;
        });

        ready.await();
        go.countDown();
        f1.get();
        f2.get();
        pool.shutdown();

        assertThat(wins.get()).isEqualTo(1);
        assertThat(conflicts.get()).isEqualTo(1);
    }

    private static GatewayResponse<Void> translateThroughGateway(
        String path,
        String requestId,
        InternalProblem problem
    ) {
        return app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, path, "POST", Map.of("X-Request-Id", requestId), null),
            problem
        );
    }

    private static int countActiveLinesBetween(UUID resourceId, Instant start, Instant end) throws SQLException {
        try (Connection c = dbaApiDataSource.getConnection();
             PreparedStatement ps = c.prepareStatement("""
                 SELECT count(*)
                 FROM reservations.reservation_line
                 WHERE resource_id = ?
                   AND status = 'ACTIVE'
                   AND tstzrange(start_at, end_at, '[)') && tstzrange(?, ?, '[)')
                 """)) {
            ps.setObject(1, resourceId);
            ps.setObject(2, start.atOffset(ZoneOffset.UTC));
            ps.setObject(3, end.atOffset(ZoneOffset.UTC));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static void assertZeroPiiOutsideAccessSchema(List<String> forbiddenTokens) throws SQLException {
        try (Connection c = dbaApiDataSource.getConnection();
             Statement st = c.createStatement()) {
            try (ResultSet rs = st.executeQuery(
                "SELECT details_json::text FROM traceability.audit_log"
            )) {
                while (rs.next()) {
                    String payload = rs.getString(1);
                    for (String token : forbiddenTokens) {
                        assertThat(payload).doesNotContain(token);
                    }
                }
            }
            try (ResultSet rs = st.executeQuery(
                "SELECT snapshot_after_json::text FROM traceability.reservation_history"
            )) {
                while (rs.next()) {
                    String payload = rs.getString(1);
                    for (String token : forbiddenTokens) {
                        assertThat(payload).doesNotContain(token);
                    }
                }
            }
        }
    }

    private static UUID seedBootstrapAdmin(UUID orgId, String address, String secret) {
        return app.resourcehub.access.business.B.users().createConsoleUser(
            orgId,
            new CreateConsoleUserCommand(
                UserRole.AD,
                address,
                "Admin HITO01",
                "+34600000000",
                secret.toCharArray(),
                null
            )
        ).id();
    }

    private static CatalogResource createResource(
        ActorContext actor,
        UUID typeId,
        String code,
        String name,
        UUID linkedUserId
    ) {
        return app.resourcehub.resources.api.A.consoleCatalog().createResource(
            actor,
            new CreateResourceCommand(typeId, code, name, null, 1, false, false, linkedUserId),
            "req-" + code,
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
