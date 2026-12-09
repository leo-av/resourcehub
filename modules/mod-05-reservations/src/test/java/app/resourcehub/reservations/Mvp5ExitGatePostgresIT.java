package app.resourcehub.reservations;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.events.business.structs.DispatchNotificationCommand;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.IdempotencyDecision;
import app.resourcehub.events.business.structs.IdempotencyStatus;
import app.resourcehub.events.business.structs.NotificationChannelCode;
import app.resourcehub.events.business.structs.NotificationDispatch;
import app.resourcehub.events.business.structs.NotificationDispatchStatus;
import app.resourcehub.events.business.structs.OutboxRelayReport;
import app.resourcehub.events.business.structs.TransientNotificationPayload;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.B;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.RecurringSeriesResult;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.SeriesConflictPolicy;
import app.resourcehub.reservations.business.structs.SeriesFrequency;
import app.resourcehub.reservations.business.structs.SeriesModificationScope;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.reservations.business.structs.WaitlistStatus;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.traceability.business.structs.AuditLogEntry;
import app.resourcehub.traceability.business.structs.AuditLogFilter;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import app.resourcehub.traceability.business.structs.ReservationHistoryEntry;
import java.io.PrintWriter;
import java.net.URI;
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
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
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

@DisplayName("TT-064 [MVP-5 Exit Gate / PRU-03..10] — Certificación Integral Flujos Avanzados + COMP-GW en PG 16+")
class Mvp5ExitGatePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final String DEMO_HOST = "resourcehub-demo.resourcehub.app";
    private static final Instant T0 = Instant.parse("2027-03-14T08:00:00Z");

    private static final MutableClock TEST_CLOCK = new MutableClock(T0);
    private static final AtomicReference<OrganizationContext> ACTIVE_ORG = new AtomicReference<>();
    private static final AtomicBoolean FAIL_NEXT_OUTBOX_DELIVERY = new AtomicBoolean(false);
    private static final List<TransientNotificationPayload> DELIVERED_EMAILS = new CopyOnWriteArrayList<>();
    private static final List<DomainEventEnvelope> PUBLISHED_EVENTS = new CopyOnWriteArrayList<>();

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
        app.resourcehub.access.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.resources.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.availability.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.traceability.XF.init(dbaApiDataSource, TEST_CLOCK, actorIds -> Map.of());
        app.resourcehub.gateway.XF.init(
            () -> app.resourcehub.platform.business.B.errorCatalog().loadErrorCatalog(),
            TEST_CLOCK
        );
        app.resourcehub.events.XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            (DomainEventEnvelope env) -> {
                if (FAIL_NEXT_OUTBOX_DELIVERY.compareAndSet(true, false)) {
                    throw new IllegalStateException("Transient Outbox relay failure simulated for PRU-10");
                }
                PUBLISHED_EVENTS.add(env);
                OrganizationContext orgCtx = ACTIVE_ORG.get();
                if (orgCtx != null) {
                    B.waitlist().onDomainEvent(env, orgCtx);
                }
            },
            null,
            DELIVERED_EMAILS::add
        );
        XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            null,
            null,
            actorIds -> Map.of(),
            null,
            null,
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> s.approvalExpirationWindowHours())
                .orElse(24),
            null,
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> new WaitlistSettings(s.waitlistMaxEntries(), s.waitlistOfferWindowMinutes()))
                .orElse(WaitlistSettings.DEFAULT)
        );
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.events.XF.terminate();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("TT-064 [AC-011/014/015/016/017 + PRU-05/07/10]: Exit Gate Integral MVP-5 en PG 16+")
    void shouldCertifyAllMvp5CapabilitiesEndToEndWithTripleAssertionAndZeroPii() throws SQLException {
        DELIVERED_EMAILS.clear();
        PUBLISHED_EVENTS.clear();
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgCtx = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());
        ACTIVE_ORG.set(orgCtx);

        UUID bootstrapAdminId = UUID.fromString("01969900-0001-7000-8000-000000000001");
        ActorContext bootstrapAdmin = new ActorContext(
            bootstrapAdminId, org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );

        // 0. Crear identidades reales con PII confinada en MOD-02 (access.personal_data)
        UserManagement adminUser = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.AD, "admin@mvp5.es", "Admin MVP5", "+34600000001", "PassMvp5!123".toCharArray(), null
            ),
            "req-mvp5-u-ad",
            TEST_CLOCK
        ).data();
        UserManagement clientOneUser = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.US, "cliente1@mvp5.es", "Cliente Uno", "+34600000002", "PassMvp5!123".toCharArray(), null
            ),
            "req-mvp5-u-c1",
            TEST_CLOCK
        ).data();
        UserManagement clientTwoUser = app.resourcehub.access.api.A.consoleUsers().createUser(
            bootstrapAdmin,
            new CreateConsoleUserCommand(
                UserRole.US, "cliente2@mvp5.es", "Cliente Dos", "+34600000003", "PassMvp5!123".toCharArray(), null
            ),
            "req-mvp5-u-c2",
            TEST_CLOCK
        ).data();

        ActorContext admin = actor(adminUser.id(), org.id(), "AD", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext c1 = actor(clientOneUser.id(), org.id(), "US", OperationalScope.AMB_01_CLIENT);
        ActorContext c2 = actor(clientTwoUser.id(), org.id(), "US", OperationalScope.AMB_01_CLIENT);

        // Crear recursos de prueba (sala normal + sala con aprobacion requerida)
        ResourceType roomType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("MVP5_SALA", "Salas MVP5", "Certificacion MVP-5", ResourceNature.SPACE),
            "req-mvp5-rtype",
            TEST_CLOCK
        ).data();
        CatalogResource stdRoom = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "STD-M5", "Sala Estandar MVP5", null, 1, false, false, null),
            "req-mvp5-rstd",
            TEST_CLOCK
        ).data();
        CatalogResource approvalRoom = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "APR-M5", "Auditorio Aprobacion", null, 1, true, false, null),
            "req-mvp5-rapr",
            TEST_CLOCK
        ).data();

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            fullWeek.add(new WeeklyScheduleEntry(day, LocalTime.of(8, 0), LocalTime.of(22, 0), null, null));
        }
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, stdRoom.id(), fullWeek, "req-mvp5-sched-1", TEST_CLOCK
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, approvalRoom.id(), fullWeek, "req-mvp5-sched-2", TEST_CLOCK
        );

        // =========================================================================
        // BLOQUE A — AC-011: Idempotencia SHA-256 + COMP-GW (400801 / 500801)
        // =========================================================================
        String idemKey = "idem-mvp5-" + UUID.randomUUID();
        String canonicalPayload = "{\"resource\":\"" + stdRoom.id() + "\",\"slot\":\"2027-03-16T09:00Z\"}";
        IdempotencyDecision started = app.resourcehub.events.business.B.idempotency().checkOrStartIdempotentOp(
            c1.userId().toString(), "RESERVATION_CREATE", idemKey, canonicalPayload, Duration.ofHours(2)
        );
        assertThat(started.status()).isEqualTo(IdempotencyStatus.STARTED);

        GatewayRequest inProgressReq = gatewayPost("/api/v1/app/reservations", "req-idem-inprog");
        EventsBusinessException inProgressEx = catchThrowableOfType(
            () -> app.resourcehub.events.business.B.idempotency().checkOrStartIdempotentOp(
                c1.userId().toString(), "RESERVATION_CREATE", idemKey, canonicalPayload, Duration.ofHours(2)
            ),
            EventsBusinessException.class
        );
        assertThat(inProgressEx).isNotNull();
        GatewayResponse<Void> gw400801 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            inProgressReq,
            eventsProblem(inProgressEx, 409, inProgressReq.path(), "req-idem-inprog")
        );
        assertThat(gw400801.httpStatus()).isEqualTo(409);
        assertThat(gw400801.body().code()).isEqualTo(400801);

        Reservation createdIdempotent = A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                stdRoom.id(), Instant.parse("2027-03-16T09:00:00Z"), Instant.parse("2027-03-16T10:00:00Z"), 1
            )), null),
            orgCtx,
            "req-idem-create",
            TEST_CLOCK
        ).data();
        app.resourcehub.events.business.B.idempotency().completeIdempotentOp(
            c1.userId().toString(), "RESERVATION_CREATE", idemKey, "ACCEPTED",
            "{\"reservationId\":\"" + createdIdempotent.id() + "\"}"
        );

        IdempotencyDecision replay = app.resourcehub.events.business.B.idempotency().checkOrStartIdempotentOp(
            c1.userId().toString(), "RESERVATION_CREATE", idemKey, canonicalPayload, Duration.ofHours(2)
        );
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.responseBodyJson()).contains(createdIdempotent.id().toString());

        GatewayRequest mismatchReq = gatewayPost("/api/v1/app/reservations", "req-idem-mismatch");
        EventsBusinessException mismatchEx = catchThrowableOfType(
            () -> app.resourcehub.events.business.B.idempotency().checkOrStartIdempotentOp(
                c1.userId().toString(), "RESERVATION_CREATE", idemKey, "{\"other\":true}", Duration.ofHours(2)
            ),
            EventsBusinessException.class
        );
        assertThat(mismatchEx).isNotNull();
        GatewayResponse<Void> gw500801 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            mismatchReq,
            eventsProblem(mismatchEx, 422, mismatchReq.path(), "req-idem-mismatch")
        );
        assertThat(gw500801.httpStatus()).isEqualTo(422);
        assertThat(gw500801.body().code()).isEqualTo(500801);

        // =========================================================================
        // BLOQUE B — AC-014 + PRU-10: PENDING, expiración en línea, APPROVE y Outbox retry
        // =========================================================================
        TEST_CLOCK.setInstant(T0);
        Reservation pending1 = A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                approvalRoom.id(), Instant.parse("2027-03-18T10:00:00Z"), Instant.parse("2027-03-18T11:00:00Z"), 1
            )), null),
            orgCtx,
            "req-apr-p1",
            TEST_CLOCK
        ).data();
        assertThat(pending1.status()).isEqualTo(ReservationStatus.PENDING);

        // Expiración síncrona en línea sin ejecutar job periódico (expires_at + 1ms)
        TEST_CLOCK.setInstant(pending1.expiresAt().plusMillis(1));
        Reservation pending2 = A.appReservations().createReservation(
            c2,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                approvalRoom.id(), Instant.parse("2027-03-18T10:00:00Z"), Instant.parse("2027-03-18T11:00:00Z"), 1
            )), null),
            orgCtx,
            "req-apr-p2",
            TEST_CLOCK
        ).data();
        assertThat(pending2.status()).isEqualTo(ReservationStatus.PENDING);
        assertThat(A.appReservations().getOwnReservation(c1, pending1.id(), "req-chk-p1", TEST_CLOCK)
            .data().status()).isEqualTo(ReservationStatus.EXPIRED);

        Reservation approved2 = A.consoleReservations().approveReservation(
            admin, pending2.id(), new ApproveReservationCommand("Aprobada en puerta MVP-5"),
            orgCtx, "req-apr-ok", TEST_CLOCK
        ).data();
        assertThat(approved2.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // PRU-10: fallo transitorio en primer relay -> retried=1; avance de reloj -> retry publicado
        FAIL_NEXT_OUTBOX_DELIVERY.set(true);
        OutboxRelayReport firstRelay = app.resourcehub.events.business.B.outbox().relayPendingBatch(20);
        assertThat(firstRelay.retriedCount()).isGreaterThanOrEqualTo(1);

        TEST_CLOCK.setInstant(TEST_CLOCK.instant().plusSeconds(30));
        OutboxRelayReport secondRelay = app.resourcehub.events.business.B.outbox().relayPendingBatch(20);
        assertThat(secondRelay.publishedCount()).isGreaterThanOrEqualTo(1);

        DomainEventEnvelope approvedEvent = PUBLISHED_EVENTS.stream()
            .filter(env -> approved2.id().equals(env.aggregateId())
                && "RESERVATION_APPROVED".equals(env.eventType()))
            .findFirst()
            .orElseThrow();
        NotificationDispatch dispatched = app.resourcehub.events.business.B.notifications().dispatchNotification(
            new DispatchNotificationCommand(
                approvedEvent.id(),
                clientTwoUser.id(),
                "RESERVATION_APPROVED",
                NotificationChannelCode.TRANSACTIONAL_MAIL,
                "req-notif-apr",
                "Reserva aprobada en ResourceHub"
            )
        );
        assertThat(dispatched.status()).isEqualTo(NotificationDispatchStatus.SENT);
        assertThat(DELIVERED_EMAILS).anySatisfy(mail -> {
            assertThat(mail.deliveryAddress()).isEqualTo("cliente2@mvp5.es");
            assertThat(mail.displayLabel()).isEqualTo("Cliente Dos");
        });

        // =========================================================================
        // BLOQUE C — AC-015 / AC-016: Series recurrentes en Europe/Madrid cruzando DST marzo
        // =========================================================================
        TEST_CLOCK.setInstant(Instant.parse("2027-03-19T08:00:00Z"));
        // Ocupar la ocurrencia intermedia (2027-03-28 10:00 Europe/Madrid = 08:00Z por cambio DST a CEST)
        A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                stdRoom.id(), Instant.parse("2027-03-28T08:00:00Z"), Instant.parse("2027-03-28T09:00:00Z"), 1
            )), null),
            orgCtx,
            "req-dst-conflict",
            TEST_CLOCK
        );

        RecurringSeriesResult dstSeries = A.appReservations().createRecurringSeries(
            c2,
            new CreateRecurringSeriesCommand(
                stdRoom.id(),
                SeriesFrequency.WEEKLY,
                Set.of(DayOfWeek.SUNDAY),
                SeriesConflictPolicy.SKIP_CONFLICTS,
                LocalTime.of(10, 0),
                60,
                LocalDate.of(2027, 3, 21),
                3
            ),
            orgCtx,
            "req-dst-series",
            TEST_CLOCK
        ).data();
        assertThat(dstSeries.series().createdOccurrences()).isEqualTo(2);
        assertThat(dstSeries.series().skippedOccurrences()).isEqualTo(1);
        assertThat(dstSeries.reservations()).hasSize(2);
        assertThat(dstSeries.reservations().get(0).lines().getFirst().startAt())
            .isEqualTo(Instant.parse("2027-03-21T09:00:00Z"));
        assertThat(dstSeries.reservations().get(1).lines().getFirst().startAt())
            .isEqualTo(Instant.parse("2027-04-04T08:00:00Z"));

        RecurringSeriesResult editedSeries = A.appReservations().modifyRecurringSeries(
            c2,
            dstSeries.series().id(),
            new ModifyRecurringSeriesCommand(
                SeriesModificationScope.THIS_AND_FOLLOWING,
                dstSeries.reservations().get(1).id(),
                false,
                LocalTime.of(11, 0),
                60,
                null,
                SeriesConflictPolicy.ALL_OR_NOTHING
            ),
            orgCtx,
            "req-dst-mod",
            TEST_CLOCK
        ).data();
        assertThat(editedSeries.reservations()).anySatisfy(r ->
            assertThat(r.lines().getFirst().startAt()).isEqualTo(Instant.parse("2027-04-04T09:00:00Z"))
        );

        // =========================================================================
        // BLOQUE D — AC-017 + PRU-05: Waitlist sin retención -> Outbox -> Promoción + Triple Aserción
        // =========================================================================
        Instant wlStart = Instant.parse("2027-04-12T14:00:00Z");
        Instant wlEnd = Instant.parse("2027-04-12T15:00:00Z");
        Reservation held = A.appReservations().createReservation(
            c1,
            new CreateReservationCommand(List.of(new ReservationLineRequest(stdRoom.id(), wlStart, wlEnd, 1)), null),
            orgCtx,
            "req-wl-held",
            TEST_CLOCK
        ).data();

        WaitlistEntry wlEntry = A.appReservations().joinWaitlist(
            c2,
            new JoinWaitlistCommand(stdRoom.id(), wlStart, wlEnd, 1, WaitlistPromotionMode.OFFER),
            orgCtx,
            "req-wl-join",
            TEST_CLOCK
        ).data();
        assertThat(wlEntry.status()).isEqualTo(WaitlistStatus.ACTIVA);

        String cancelReqId = "req-mvp5-triple-cancel";
        ResponseWrapper<Reservation> cancelWrapper = A.appReservations().cancelReservation(
            c1, held.id(), cancelReqId, TEST_CLOCK
        );
        GatewayResponse<Reservation> gwCancel = app.resourcehub.gateway.api.A.edgeGateway()
            .handleResponse(gatewayPost("/api/v1/app/reservations/" + held.id() + "/cancel", cancelReqId),
                200, cancelWrapper);
        assertThat(gwCancel.httpStatus()).isEqualTo(200);
        assertThat(gwCancel.body().code()).isZero();
        assertThat(gwCancel.body().requestId()).isEqualTo(cancelReqId);

        // Triple Aserción (PRU-05): (a) ResponseWrapper OK; (b) estado SQL; (c) histórico + audit REQUIRES_NEW + outbox
        Reservation reloaded = A.appReservations().getOwnReservation(c1, held.id(), "req-chk-cancel", TEST_CLOCK).data();
        assertThat(reloaded.status()).isEqualTo(ReservationStatus.CANCELLED);

        List<ReservationHistoryEntry> hist = app.resourcehub.traceability.api.A.appHistory()
            .getReservationHistory(c1, held.id(), "req-hist-cancel", TEST_CLOCK).data();
        assertThat(hist).extracting(ReservationHistoryEntry::changeType)
            .containsExactly(HistoryChangeType.CREATED, HistoryChangeType.CANCELLED);

        List<AuditLogEntry> cancelAudits = app.resourcehub.traceability.business.B.audit()
            .listAuditLogs(
                admin,
                new AuditLogFilter(null, "RESERVATION_CANCEL", AuditOutcome.ACCEPTED, cancelReqId, null, null),
                1,
                10
            )
            .items();
        assertThat(cancelAudits).hasSize(1);
        assertThat(cancelAudits.getFirst().correlationId()).isEqualTo(cancelReqId);

        // Relay Outbox dispara promoción automática de waitlist OFFER -> aceptación -> CONFIRMED
        OutboxRelayReport wlRelay = app.resourcehub.events.business.B.outbox().relayPendingBatch(20);
        assertThat(wlRelay.publishedCount()).isGreaterThanOrEqualTo(1);

        WaitlistEntry offered = A.appReservations().listOwnWaitlist(c2, "req-wl-mine", TEST_CLOCK)
            .data().getFirst();
        assertThat(offered.status()).isEqualTo(WaitlistStatus.OFRECIDA);

        Reservation acceptedPromoted = A.appReservations().acceptWaitlistOffer(
            c2, offered.id(), orgCtx, "req-wl-accept", TEST_CLOCK
        ).data();
        assertThat(acceptedPromoted.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Verificación forense 0-PII fuera de MOD-02 access (events, reservations, traceability)
        assertZeroPiiInNonAccessSchemas(Set.of("cliente1@mvp5.es", "cliente2@mvp5.es", "admin@mvp5.es",
            "Cliente Uno", "Cliente Dos", "Admin MVP5"));
    }

    private static void assertZeroPiiInNonAccessSchemas(Set<String> piiNeedles) throws SQLException {
        String sql = """
            SELECT payload_json::text FROM events.domain_event_outbox
            UNION ALL
            SELECT response_body_json::text FROM events.idempotent_operation
            UNION ALL
            SELECT details_json::text FROM traceability.audit_log
            UNION ALL
            SELECT snapshot_after_json::text FROM traceability.reservation_history
            """;
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                String rowText = rs.getString(1);
                if (rowText == null) {
                    continue;
                }
                for (String needle : piiNeedles) {
                    assertThat(rowText).doesNotContain(needle);
                }
            }
        }
    }

    private static ActorContext actor(UUID userId, UUID orgId, String role, OperationalScope scope) {
        return new ActorContext(userId, orgId, ActorType.USER, role, scope, null, Set.of());
    }

    private static GatewayRequest gatewayPost(String path, String requestId) {
        return new GatewayRequest(DEMO_HOST, path, "POST", Map.of("X-Request-Id", requestId), null);
    }

    private static InternalProblem eventsProblem(
        EventsBusinessException ex,
        int status,
        String path,
        String requestId
    ) {
        return new InternalProblem(
            URI.create("urn:resourcehub:error:" + ex.getErrorCode().name()),
            ex.getErrorCode().name(),
            status,
            ex.getMessage(),
            path,
            ex.getErrorCode(),
            requestId,
            null,
            List.of(),
            List.of(),
            List.of()
        );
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

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void setInstant(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private record SimpleDriverDataSource(String jdbcUrl, String username, String password) implements DataSource {
        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }

        @Override
        public Connection getConnection(String u, String p) throws SQLException {
            return DriverManager.getConnection(jdbcUrl, u, p);
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int s) {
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
        public <T> T unwrap(Class<T> i) throws SQLException {
            throw new SQLException("Not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> i) {
            return false;
        }
    }
}
