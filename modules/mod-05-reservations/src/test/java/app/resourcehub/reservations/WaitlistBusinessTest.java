package app.resourcehub.reservations;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.logic.instance.ScheduleBusiness;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.availability.repository.logic.local.TemporalBlockRepository;
import app.resourcehub.availability.repository.logic.local.WeeklyScheduleRepository;
import app.resourcehub.availability.repository.structs.StoredRecurringSchedule;
import app.resourcehub.availability.repository.structs.StoredTemporalBlock;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.events.business.structs.OutboxPublishStatus;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.reservations.api.logic.services.AppReservationService;
import app.resourcehub.reservations.business.logic.instance.EffectiveAvailabilityBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.logic.instance.WaitlistBusiness;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.reservations.business.structs.WaitlistPromotionResult;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.reservations.business.structs.WaitlistStatus;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.logic.local.WaitlistRepository;
import app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredWaitlistAcceptOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistCancelOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistEntry;
import app.resourcehub.reservations.repository.structs.StoredWaitlistExpiredOffer;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.repository.logic.local.AuditLogRepository;
import app.resourcehub.traceability.repository.logic.local.ReservationHistoryRepository;
import app.resourcehub.traceability.repository.structs.StoredAuditLog;
import app.resourcehub.traceability.repository.structs.StoredReservationHistory;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-059 & TT-060 [PRU-01 / RN-FLU-003 / AC-017] — Lista de Espera sin Retención y Promoción")
class WaitlistBusinessTest {

    private static final Instant T0 = Instant.parse("2027-04-01T08:00:00Z");
    private static final Instant SLOT_START = Instant.parse("2027-04-08T10:00:00Z");
    private static final Instant SLOT_END = Instant.parse("2027-04-08T11:00:00Z");
    private static final UUID ORG_ID = UUID.fromString("01936a00-0000-7000-8000-000000000001");
    private static final OrganizationContext ORG_CTX =
        new OrganizationContext(ORG_ID, "resourcehub-demo", "Europe/Madrid");
    private static final UUID TYPE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000010");
    private static final UUID COURT_ID = UUID.fromString("01936b00-0000-7000-8000-000000000060");

    private static final ActorContext CLIENT_1 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000001"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext CLIENT_2 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000002"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext CLIENT_3 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000003"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext CLIENT_HOLDER = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000009"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );

    private MutableClock clock;
    private Map<UUID, CatalogResource> catalog;
    private InMemoryReservationRepo reservationRepo;
    private InMemoryWaitlistRepo waitlistRepo;
    private InMemoryOutboxRepo outboxRepo;
    private EffectiveAvailabilityBusiness availabilityBusiness;
    private ReservationBusiness reservationBusiness;
    private WaitlistBusiness waitlistBusiness;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        InMemoryWeeklyScheduleRepo scheduleRepo = new InMemoryWeeklyScheduleRepo();
        InMemoryTemporalBlockRepo blockRepo = new InMemoryTemporalBlockRepo();
        reservationRepo = new InMemoryReservationRepo();
        waitlistRepo = new InMemoryWaitlistRepo(reservationRepo);
        InMemoryHistoryRepo historyRepo = new InMemoryHistoryRepo();
        InMemoryAuditRepo auditRepo = new InMemoryAuditRepo();
        outboxRepo = new InMemoryOutboxRepo();
        ReservationHistoryBusiness historyBusiness = new ReservationHistoryBusiness(historyRepo, clock);
        AuditLogBusiness auditBusiness = new AuditLogBusiness(auditRepo, clock);
        OutboxPublisherBusiness outboxBusiness = new OutboxPublisherBusiness(outboxRepo, e -> {
        }, clock);

        catalog = new LinkedHashMap<>();
        catalog.put(COURT_ID, new CatalogResource(
            COURT_ID, TYPE_ID, "PISTA-1", "Pista Central", null,
            ResourceStatus.AVAILABLE, 1, false, false, null, COURT_ID, "/PISTA-1", (short) 0,
            null, T0, T0
        ));
        Function<UUID, CatalogResource> catalogLookup = id -> catalog.get(id);
        ScheduleBusiness scheduleBusiness = new ScheduleBusiness(scheduleRepo, catalogLookup, clock);
        AvailabilityRulesBusiness rulesBusiness = new AvailabilityRulesBusiness(
            blockRepo, scheduleBusiness, catalogLookup, clock
        );
        availabilityBusiness = new EffectiveAvailabilityBusiness(reservationRepo, () -> rulesBusiness, catalogLookup, clock);
        reservationBusiness = new ReservationBusiness(
            reservationRepo,
            () -> scheduleBusiness,
            () -> rulesBusiness,
            catalogLookup,
            clock,
            () -> historyBusiness,
            () -> auditBusiness,
            () -> outboxBusiness,
            null,
            id -> true,
            ids -> Map.of(),
            null
        );
        waitlistBusiness = new WaitlistBusiness(
            waitlistRepo,
            reservationRepo,
            reservationBusiness,
            availabilityBusiness,
            catalogLookup,
            clock
        );

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int d = 1; d <= 7; d++) {
            fullWeek.add(new WeeklyScheduleEntry(d, LocalTime.of(8, 0), LocalTime.of(22, 0), null, null));
        }
        scheduleBusiness.replaceWeeklySchedules(COURT_ID, fullWeek);
    }

    @AfterEach
    void tearDown() {
        app.resourcehub.reservations.business.B.terminate();
    }

    @Test
    @DisplayName("TT-059 [PRU-01 / RN-FLU-003]: Rechaza 500503 si hay hueco, 500502 si cola llena y ACTIVA consumo 0")
    void shouldRejectJoinWhenSlotAvailableOrQueueFullAndNeverRetainCapacityWhileActive() {
        // 1. Hueco libre -> BOOKING_WAITLIST_SLOT_AVAILABLE (500503, HTTP 422)
        ReservationsBusinessException freeEx = catchThrowableOfType(
            () -> waitlistBusiness.joinWaitlist(
                CLIENT_1,
                new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
                ORG_CTX,
                "corr-wl-free"
            ),
            ReservationsBusinessException.class
        );
        assertThat(freeEx).isNotNull();
        assertThat(freeEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_WAITLIST_SLOT_AVAILABLE);
        assertThat(new AppReservationService().toInternalProblem(freeEx, "/api/v1/app/waitlist", "corr-wl-free")
            .status()).isEqualTo(422);

        // 2. Ocupar pista e inscribir con tope waitlistMaxEntries = 2
        reservationBusiness.createReservation(
            CLIENT_HOLDER,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(COURT_ID, SLOT_START, SLOT_END, 1)
            ), null),
            ORG_CTX,
            "corr-fill"
        );
        waitlistBusiness.registerWaitlistSettingsLookup(() -> new WaitlistSettings(2, 15));

        WaitlistEntry e1 = waitlistBusiness.joinWaitlist(
            CLIENT_1,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-wl-1"
        );
        assertThat(e1.status()).isEqualTo(WaitlistStatus.ACTIVA);
        assertThat(e1.offeredReservationId()).isNull();

        waitlistBusiness.joinWaitlist(
            CLIENT_2,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-wl-2"
        );

        // 3. Cola llena -> BOOKING_WAITLIST_FULL (500502, HTTP 422)
        ReservationsBusinessException fullEx = catchThrowableOfType(
            () -> waitlistBusiness.joinWaitlist(
                CLIENT_3,
                new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
                ORG_CTX,
                "corr-wl-full"
            ),
            ReservationsBusinessException.class
        );
        assertThat(fullEx).isNotNull();
        assertThat(fullEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_WAITLIST_FULL);
        assertThat(new AppReservationService().toInternalProblem(fullEx, "/api/v1/app/waitlist", "corr-wl-full")
            .status()).isEqualTo(422);

        // 4. RN-FLU-003: entradas ACTIVA consumen 0 unidades (pero la reserva previa sigue bloqueando la franja)
        EffectiveAvailability availWithQueue = availabilityBusiness.calculate(COURT_ID, SLOT_START, SLOT_END, ORG_CTX);
        assertThat(availWithQueue.availableWindows()).isEmpty();
        assertThat(reservationRepo.findActiveLinesOverlapping(COURT_ID, SLOT_START, SLOT_END, clock.instant()))
            .hasSize(1);
    }

    @Test
    @DisplayName("TT-060 [PRU-01 / AC-017]: Promoción prioritaria OFFER, retención temporal y salto tras caducar")
    void shouldPromoteHigherPriorityFirstInOfferModeAndJumpToSecondOnExpiration() {
        Reservation holderRes = reservationBusiness.createReservation(
            CLIENT_HOLDER,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(COURT_ID, SLOT_START, SLOT_END, 1)
            ), null),
            ORG_CTX,
            "corr-holder-occ"
        );

        waitlistBusiness.registerPriorityScoreResolver(
            (holderId, resourceId) -> CLIENT_2.userId().equals(holderId) ? 100 : 0
        );
        waitlistBusiness.registerWaitlistSettingsLookup(() -> new WaitlistSettings(50, 15));

        // U1 llega antes (t=09:00) prioridad 0; U2 llega después (t=09:05) prioridad 100
        clock.setInstant(Instant.parse("2027-04-01T09:00:00Z"));
        WaitlistEntry u1Entry = waitlistBusiness.joinWaitlist(
            CLIENT_1,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-u1-join"
        );
        clock.setInstant(Instant.parse("2027-04-01T09:05:00Z"));
        WaitlistEntry u2Entry = waitlistBusiness.joinWaitlist(
            CLIENT_2,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-u2-join"
        );
        assertThat(u2Entry.priorityScore()).isEqualTo(100);

        // Titular cancela -> evento RESERVATION_CANCELLED en Outbox -> WaitlistBusiness promueve a U2 primero
        clock.setInstant(Instant.parse("2027-04-01T10:00:00Z"));
        reservationBusiness.cancelReservation(CLIENT_HOLDER, holderRes.id(), "corr-holder-cancel");
        StoredOutboxEvent cancelEv = outboxRepo.events.stream()
            .filter(e -> "RESERVATION_CANCELLED".equals(e.eventType()))
            .findFirst()
            .orElseThrow();

        WaitlistPromotionResult promo1 = waitlistBusiness.onDomainEvent(toEnvelope(cancelEv), ORG_CTX);
        assertThat(promo1.promotedCount()).isEqualTo(1);
        assertThat(promo1.updatedEntries()).hasSize(1);
        assertThat(promo1.updatedEntries().get(0).id()).isEqualTo(u2Entry.id());
        assertThat(promo1.updatedEntries().get(0).status()).isEqualTo(WaitlistStatus.OFRECIDA);
        assertThat(promo1.createdReservations().get(0).status()).isEqualTo(ReservationStatus.PENDING);
        assertThat(promo1.createdReservations().get(0).pendingReason()).isEqualTo("WAITLIST_OFFER");

        // Mientras la oferta a U2 sigue vigente, U3 no puede colarse (BOOKING_CONFLICT)
        ReservationsBusinessException conflictEx = catchThrowableOfType(
            () -> reservationBusiness.createReservation(
                CLIENT_3,
                new CreateReservationCommand(List.of(
                    new ReservationLineRequest(COURT_ID, SLOT_START, SLOT_END, 1)
                ), null),
                ORG_CTX,
                "corr-u3-steal"
            ),
            ReservationsBusinessException.class
        );
        assertThat(conflictEx).isNotNull();
        assertThat(conflictEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);

        // Transcurren 16 min (expira waitlistOfferWindow=15m): U2 caduca y salta a U1
        clock.advance(Duration.ofMinutes(16));
        WaitlistPromotionResult jumpResult = waitlistBusiness.expireStaleOffersAndPromoteNext(
            COURT_ID, SLOT_START, SLOT_END, ORG_CTX, "corr-jump-next"
        );
        assertThat(jumpResult.expiredOfferCount()).isEqualTo(1);
        assertThat(jumpResult.promotedCount()).isEqualTo(1);
        assertThat(waitlistRepo.findById(u2Entry.id()).orElseThrow().status()).isEqualTo("CADUCADA");
        assertThat(reservationRepo.findById(promo1.createdReservations().get(0).id()).orElseThrow()
            .reservation().status()).isEqualTo("EXPIRED");
        assertThat(waitlistRepo.findById(u1Entry.id()).orElseThrow().status()).isEqualTo("OFRECIDA");

        // U1 acepta la oferta -> reserva CONFIRMED y entrada ACEPTADA
        Reservation confirmedU1 = waitlistBusiness.acceptWaitlistOffer(
            CLIENT_1, u1Entry.id(), ORG_CTX, "corr-u1-accept"
        );
        assertThat(confirmedU1.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(confirmedU1.pendingReason()).isNull();
        assertThat(waitlistRepo.findById(u1Entry.id()).orElseThrow().status()).isEqualTo("ACEPTADA");
    }

    @Test
    @DisplayName("TT-060 [PRU-01]: Modo AUTOMATIC confirma directo por FIFO y bloquea promoción si DISABLED")
    void shouldPromoteDirectlyInAutomaticModeAndSkipIfResourceDisabled() {
        Reservation holderRes = reservationBusiness.createReservation(
            CLIENT_HOLDER,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(COURT_ID, SLOT_START, SLOT_END, 1)
            ), null),
            ORG_CTX,
            "corr-auto-occ"
        );

        clock.setInstant(Instant.parse("2027-04-01T09:00:00Z"));
        WaitlistEntry first = waitlistBusiness.joinWaitlist(
            CLIENT_1,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.AUTOMATIC),
            ORG_CTX,
            "corr-auto-1"
        );
        clock.setInstant(Instant.parse("2027-04-01T09:02:00Z"));
        WaitlistEntry second = waitlistBusiness.joinWaitlist(
            CLIENT_2,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.AUTOMATIC),
            ORG_CTX,
            "corr-auto-2"
        );

        // Si el recurso está DISABLED no promueve nadie (RN-CAT-002)
        CatalogResource base = catalog.get(COURT_ID);
        catalog.put(COURT_ID, new CatalogResource(
            base.id(), base.resourceTypeId(), base.code(), base.name(), base.description(),
            ResourceStatus.DISABLED, base.capacity(), base.requiresApproval(), base.allowProfessionalApproval(),
            base.parentId(), base.rootId(), base.hierarchyPath(), base.depth(),
            base.linkedUserId(), base.createdAt(), base.updatedAt()
        ));
        reservationBusiness.cancelReservation(CLIENT_HOLDER, holderRes.id(), "corr-cancel-disabled");
        StoredOutboxEvent ev = outboxRepo.events.getLast();
        WaitlistPromotionResult disabledRes = waitlistBusiness.onDomainEvent(toEnvelope(ev), ORG_CTX);
        assertThat(disabledRes.promotedCount()).isZero();

        // Rehabilitado: promueve automáticamente a `first` (FIFO) como CONFIRMED
        catalog.put(COURT_ID, base);
        WaitlistPromotionResult autoRes = waitlistBusiness.onDomainEvent(toEnvelope(ev), ORG_CTX);
        assertThat(autoRes.promotedCount()).isEqualTo(1);
        assertThat(autoRes.updatedEntries().get(0).id()).isEqualTo(first.id());
        assertThat(autoRes.updatedEntries().get(0).status()).isEqualTo(WaitlistStatus.ACEPTADA);
        assertThat(autoRes.createdReservations().get(0).status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(waitlistRepo.findById(second.id()).orElseThrow().status()).isEqualTo("ACTIVA");
    }

    @Test
    @DisplayName("TT-059 & TT-060 [PRU-01]: Retirada de OFRECIDA promueve siguiente, descarta inelegible (A3) y consolida AMB-03")
    void shouldWithdrawOfferedPromoteNextDiscardIneligibleAndEnforceAccess() {
        ActorContext manager = new ActorContext(
            UUID.fromString("01936c00-0002-7000-8000-000000000001"),
            ORG_ID, ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        Reservation holderRes = reservationBusiness.createReservation(
            CLIENT_HOLDER,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(COURT_ID, SLOT_START, SLOT_END, 1)
            ), null),
            ORG_CTX,
            "corr-a3-occ"
        );

        clock.setInstant(Instant.parse("2027-04-01T09:00:00Z"));
        WaitlistEntry w1 = waitlistBusiness.joinWaitlist(
            CLIENT_1,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-a3-1"
        );
        clock.setInstant(Instant.parse("2027-04-01T09:01:00Z"));
        WaitlistEntry w2Ineligible = waitlistBusiness.joinWaitlist(
            CLIENT_2,
            new JoinWaitlistCommand(COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.OFFER),
            ORG_CTX,
            "corr-a3-2"
        );
        clock.setInstant(Instant.parse("2027-04-01T09:02:00Z"));
        WaitlistEntry w3Assisted = waitlistBusiness.joinWaitlist(
            manager,
            new JoinWaitlistCommand(
                COURT_ID, SLOT_START, SLOT_END, 1, WaitlistPromotionMode.AUTOMATIC, CLIENT_3.userId()
            ),
            ORG_CTX,
            "corr-a3-3"
        );
        assertThat(waitlistBusiness.listResourceWaitlist(manager, COURT_ID)).hasSize(3);
        assertThat(waitlistBusiness.listOwnWaitlist(CLIENT_1)).hasSize(1);

        // Cliente 2 no puede cancelar entrada ajena
        ReservationsBusinessException crossEx = catchThrowableOfType(
            () -> waitlistBusiness.cancelWaitlistEntry(CLIENT_2, w1.id(), ORG_CTX, "corr-cross"),
            ReservationsBusinessException.class
        );
        assertThat(crossEx.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        // Cancelar holderRes promueve w1 -> OFRECIDA
        reservationBusiness.cancelReservation(CLIENT_HOLDER, holderRes.id(), "corr-a3-rel");
        StoredOutboxEvent cancelEv = outboxRepo.events.getLast();
        waitlistBusiness.onDomainEvent(toEnvelope(cancelEv), ORG_CTX);
        assertThat(waitlistRepo.findById(w1.id()).orElseThrow().status()).isEqualTo("OFRECIDA");

        // w2 se vuelve inelegible (por ej. cuota/penalización); al retirarse w1 -> descarta w2 y promueve w3 (AUTOMATIC)
        waitlistBusiness.registerCandidateEligibilityChecker((h, r) -> !CLIENT_2.userId().equals(h));
        WaitlistEntry withdrawn = waitlistBusiness.cancelWaitlistEntry(CLIENT_1, w1.id(), ORG_CTX, "corr-w1-bye");
        assertThat(withdrawn.status()).isEqualTo(WaitlistStatus.RETIRADA);
        assertThat(waitlistRepo.findById(w2Ineligible.id()).orElseThrow().status()).isEqualTo("RETIRADA");
        assertThat(waitlistRepo.findById(w3Assisted.id()).orElseThrow().status()).isEqualTo("ACEPTADA");
    }

    private static DomainEventEnvelope toEnvelope(StoredOutboxEvent e) {
        return new DomainEventEnvelope(
            e.id(), e.organizationId(), e.aggregateType(), e.aggregateId(),
            e.eventType(), e.schemaVersion(), e.payloadJson(), e.correlationId(),
            OutboxPublishStatus.PENDING, e.retryCount(), e.occurredAt()
        );
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void setInstant(Instant next) {
            this.current = next;
        }

        private void advance(Duration d) {
            this.current = this.current.plus(d);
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

    private static final class InMemoryWeeklyScheduleRepo extends WeeklyScheduleRepository {
        private final Map<UUID, List<StoredRecurringSchedule>> store = new LinkedHashMap<>();

        @Override
        public List<StoredRecurringSchedule> replaceForResource(
            UUID resourceId, List<StoredRecurringSchedule> entries
        ) {
            store.put(resourceId, List.copyOf(entries));
            return entries;
        }

        @Override
        public List<StoredRecurringSchedule> findByResourceId(UUID resourceId) {
            return store.getOrDefault(resourceId, List.of());
        }
    }

    private static final class InMemoryTemporalBlockRepo extends TemporalBlockRepository {
        @Override
        public List<StoredTemporalBlock> findActiveOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd
        ) {
            return List.of();
        }
    }

    private static final class InMemoryReservationRepo extends ReservationRepository {
        private final Map<UUID, StoredReservation> headers = new LinkedHashMap<>();
        private final Map<UUID, List<StoredReservationLine>> lines = new LinkedHashMap<>();

        @Override
        public StoredInsertWithInlineExpirationOutcome insertAggregateWithCanonicalLocksAndExpiration(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> resLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Instant referenceNow,
            Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            headers.put(header.id(), header);
            lines.put(header.id(), List.copyOf(resLines));
            return new StoredInsertWithInlineExpirationOutcome(
                new StoredReservationAggregate(header, resLines), List.of()
            );
        }

        @Override
        public Optional<StoredReservationAggregate> findById(UUID reservationId) {
            StoredReservation h = headers.get(reservationId);
            return h == null
                ? Optional.empty()
                : Optional.of(new StoredReservationAggregate(h, lines.getOrDefault(reservationId, List.of())));
        }

        @Override
        public Optional<StoredReservation> updateStatus(
            UUID reservationId,
            String newStatus,
            String pendingReason,
            Instant expiresAt,
            String cancellationSource,
            UUID causedByBlockId,
            int expectedVersion,
            Instant updatedAt
        ) {
            StoredReservation prev = headers.get(reservationId);
            if (prev == null || prev.version() != expectedVersion) {
                return Optional.empty();
            }
            StoredReservation updated = new StoredReservation(
                prev.id(), prev.requesterId(), prev.holderId(), prev.originScope(),
                newStatus, pendingReason, expiresAt, prev.seriesId(), prev.seriesOccurrenceIndex(),
                prev.totalAmountMinor(), prev.currencyCode(), prev.paymentStatus(),
                prev.attendanceStatus(), prev.attendanceMarkedByUserId(), prev.attendanceMarkedAt(),
                cancellationSource, causedByBlockId, prev.version() + 1, prev.createdAt(), updatedAt
            );
            headers.put(reservationId, updated);
            if ("CANCELLED".equals(newStatus) || "REJECTED".equals(newStatus) || "EXPIRED".equals(newStatus)) {
                List<StoredReservationLine> curLines = lines.getOrDefault(reservationId, List.of());
                lines.put(reservationId, curLines.stream().map(l -> new StoredReservationLine(
                    l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                    l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), "RELEASED",
                    l.lineAmountMinor(), l.currencyCode()
                )).toList());
            }
            return Optional.of(updated);
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd, Instant referenceNow
        ) {
            List<StoredReservationLine> out = new ArrayList<>();
            for (var entry : lines.entrySet()) {
                StoredReservation hdr = headers.get(entry.getKey());
                if (hdr != null && "PENDING".equals(hdr.status()) && hdr.expiresAt() != null
                    && referenceNow != null && !referenceNow.isBefore(hdr.expiresAt())) {
                    continue;
                }
                for (StoredReservationLine l : entry.getValue()) {
                    if (l.resourceId().equals(resourceId) && "ACTIVE".equals(l.status())
                        && l.startAt().isBefore(rangeEnd) && rangeStart.isBefore(l.endAt())) {
                        out.add(l);
                    }
                }
            }
            return out;
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlappingForResources(
            List<UUID> resourceIds, Instant rangeStart, Instant rangeEnd,
            UUID excludedReservationId, Instant referenceNow
        ) {
            return List.of();
        }
    }

    private static final class InMemoryWaitlistRepo extends WaitlistRepository {
        private final InMemoryReservationRepo reservationRepo;
        private final Map<UUID, StoredWaitlistEntry> store = new LinkedHashMap<>();

        private InMemoryWaitlistRepo(InMemoryReservationRepo reservationRepo) {
            this.reservationRepo = reservationRepo;
        }

        @Override
        public StoredWaitlistEntry insertWithCanonicalLock(
            UUID canonicalRootId, StoredWaitlistEntry entry, Instant now, Runnable postLockValidator
        ) {
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            store.put(entry.id(), entry);
            return entry;
        }

        @Override
        public Optional<StoredWaitlistEntry> findById(UUID entryId) {
            return Optional.ofNullable(store.get(entryId));
        }

        @Override
        public List<StoredWaitlistEntry> findByHolderId(UUID holderId) {
            return store.values().stream().filter(e -> holderId.equals(e.holderId())).toList();
        }

        @Override
        public List<StoredWaitlistEntry> findByResourceId(UUID resourceId) {
            return store.values().stream().filter(e -> resourceId.equals(e.resourceId())).toList();
        }

        @Override
        public int countActiveOverlapping(UUID resourceId, Instant startAt, Instant endAt) {
            return (int) store.values().stream()
                .filter(e -> resourceId.equals(e.resourceId()) && "ACTIVA".equals(e.status())
                    && e.startAt().isBefore(endAt) && startAt.isBefore(e.endAt()))
                .count();
        }

        @Override
        public List<StoredWaitlistEntry> findOrderedActiveCandidatesOverlapping(
            UUID resourceId, Instant startAt, Instant endAt
        ) {
            return store.values().stream()
                .filter(e -> resourceId.equals(e.resourceId()) && "ACTIVA".equals(e.status())
                    && e.startAt().isBefore(endAt) && startAt.isBefore(e.endAt()))
                .sorted(Comparator.comparingInt(StoredWaitlistEntry::priorityScore).reversed()
                    .thenComparing(StoredWaitlistEntry::createdAt)
                    .thenComparing(StoredWaitlistEntry::id))
                .toList();
        }

        @Override
        public List<StoredWaitlistExpiredOffer> expireStaleOffers(UUID resourceId, Instant now) {
            List<StoredWaitlistExpiredOffer> expired = new ArrayList<>();
            for (StoredWaitlistEntry e : List.copyOf(store.values())) {
                if ((resourceId == null || resourceId.equals(e.resourceId()))
                    && "OFRECIDA".equals(e.status())
                    && e.offerExpiresAt() != null && !now.isBefore(e.offerExpiresAt())) {
                    StoredWaitlistEntry upd = new StoredWaitlistEntry(
                        e.id(), e.resourceId(), e.holderId(), e.requesterId(),
                        e.startAt(), e.endAt(), e.requestedUnits(), e.priorityScore(),
                        e.promotionMode(), "CADUCADA", e.offeredReservationId(), e.offerExpiresAt(),
                        e.createdAt(), now
                    );
                    store.put(e.id(), upd);
                    StoredReservation expiredRes = null;
                    if (e.offeredReservationId() != null) {
                        var resOpt = reservationRepo.findById(e.offeredReservationId());
                        if (resOpt.isPresent() && "PENDING".equals(resOpt.get().reservation().status())) {
                            expiredRes = reservationRepo.updateStatus(
                                e.offeredReservationId(), "EXPIRED", null, null, null, null,
                                resOpt.get().reservation().version(), now
                            ).orElse(null);
                        }
                    }
                    expired.add(new StoredWaitlistExpiredOffer(upd, expiredRes));
                }
            }
            return expired;
        }

        @Override
        public StoredWaitlistEntry promoteCandidateToReservationWithCanonicalLock(
            UUID canonicalRootId,
            UUID entryId,
            String targetEntryStatus,
            Instant offerExpiresAt,
            StoredReservation header,
            StoredReservationLine line,
            List<UUID> hierarchyRelatedIds,
            int resourceCapacity,
            Instant now
        ) {
            reservationRepo.headers.put(header.id(), header);
            reservationRepo.lines.put(header.id(), List.of(line));
            StoredWaitlistEntry e = store.get(entryId);
            StoredWaitlistEntry updated = new StoredWaitlistEntry(
                e.id(), e.resourceId(), e.holderId(), e.requesterId(),
                e.startAt(), e.endAt(), e.requestedUnits(), e.priorityScore(),
                e.promotionMode(), targetEntryStatus, header.id(), offerExpiresAt,
                e.createdAt(), now
            );
            store.put(entryId, updated);
            return updated;
        }

        @Override
        public void markEntryDiscarded(UUID entryId, Instant now) {
            StoredWaitlistEntry e = store.get(entryId);
            if (e != null) {
                store.put(entryId, new StoredWaitlistEntry(
                    e.id(), e.resourceId(), e.holderId(), e.requesterId(),
                    e.startAt(), e.endAt(), e.requestedUnits(), e.priorityScore(),
                    e.promotionMode(), "RETIRADA", e.offeredReservationId(), e.offerExpiresAt(),
                    e.createdAt(), now
                ));
            }
        }

        @Override
        public StoredWaitlistAcceptOutcome acceptOfferWithCanonicalLock(
            UUID canonicalRootId, UUID entryId, Instant now
        ) {
            StoredWaitlistEntry e = store.get(entryId);
            if (e == null) {
                return new StoredWaitlistAcceptOutcome(false, false, false, null, null, null);
            }
            if (!"OFRECIDA".equals(e.status()) || e.offeredReservationId() == null) {
                return new StoredWaitlistAcceptOutcome(true, false, true, e, null, null);
            }
            if (e.offerExpiresAt() != null && !now.isBefore(e.offerExpiresAt())) {
                expireStaleOffers(e.resourceId(), now);
                return new StoredWaitlistAcceptOutcome(true, true, false, store.get(entryId), null, null);
            }
            StoredReservationAggregate before = reservationRepo.findById(e.offeredReservationId()).orElseThrow();
            StoredReservation confirmed = reservationRepo.updateStatus(
                e.offeredReservationId(), "CONFIRMED", null, null, null, null,
                before.reservation().version(), now
            ).orElseThrow();
            StoredReservationAggregate after = reservationRepo.findById(e.offeredReservationId()).orElseThrow();
            StoredWaitlistEntry accepted = new StoredWaitlistEntry(
                e.id(), e.resourceId(), e.holderId(), e.requesterId(),
                e.startAt(), e.endAt(), e.requestedUnits(), e.priorityScore(),
                e.promotionMode(), "ACEPTADA", e.offeredReservationId(), e.offerExpiresAt(),
                e.createdAt(), now
            );
            store.put(entryId, accepted);
            return new StoredWaitlistAcceptOutcome(true, false, false, accepted, before, after);
        }

        @Override
        public StoredWaitlistCancelOutcome cancelEntryWithCanonicalLock(
            UUID canonicalRootId, UUID entryId, String cancellationSource, Instant now
        ) {
            StoredWaitlistEntry e = store.get(entryId);
            if (e == null) {
                return new StoredWaitlistCancelOutcome(false, false, null, null, null);
            }
            if (!"ACTIVA".equals(e.status()) && !"OFRECIDA".equals(e.status())) {
                return new StoredWaitlistCancelOutcome(true, true, e, null, null);
            }
            StoredReservationAggregate beforeRel = null;
            StoredReservationAggregate afterRel = null;
            if ("OFRECIDA".equals(e.status()) && e.offeredReservationId() != null) {
                beforeRel = reservationRepo.findById(e.offeredReservationId()).orElse(null);
                if (beforeRel != null && "PENDING".equals(beforeRel.reservation().status())) {
                    reservationRepo.updateStatus(
                        e.offeredReservationId(), "CANCELLED", null, null, cancellationSource, null,
                        beforeRel.reservation().version(), now
                    );
                    afterRel = reservationRepo.findById(e.offeredReservationId()).orElse(null);
                }
            }
            StoredWaitlistEntry withdrawn = new StoredWaitlistEntry(
                e.id(), e.resourceId(), e.holderId(), e.requesterId(),
                e.startAt(), e.endAt(), e.requestedUnits(), e.priorityScore(),
                e.promotionMode(), "RETIRADA", e.offeredReservationId(), e.offerExpiresAt(),
                e.createdAt(), now
            );
            store.put(entryId, withdrawn);
            return new StoredWaitlistCancelOutcome(true, false, withdrawn, beforeRel, afterRel);
        }
    }

    private static final class InMemoryHistoryRepo extends ReservationHistoryRepository {
        private final List<StoredReservationHistory> entries = new ArrayList<>();

        @Override
        public StoredReservationHistory insert(StoredReservationHistory entry) {
            entries.add(entry);
            return entry;
        }
    }

    private static final class InMemoryAuditRepo extends AuditLogRepository {
        private final List<StoredAuditLog> entries = new ArrayList<>();

        @Override
        public StoredAuditLog insertAutonomous(StoredAuditLog entry) {
            entries.add(entry);
            return entry;
        }
    }

    private static final class InMemoryOutboxRepo extends OutboxEventRepository {
        private final List<StoredOutboxEvent> events = new ArrayList<>();

        @Override
        public StoredOutboxEvent insert(StoredOutboxEvent event) {
            events.add(event);
            return event;
        }
    }
}
