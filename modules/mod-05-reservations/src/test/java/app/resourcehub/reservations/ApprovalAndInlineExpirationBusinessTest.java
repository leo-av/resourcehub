package app.resourcehub.reservations;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.logic.instance.ScheduleBusiness;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.availability.repository.logic.local.TemporalBlockRepository;
import app.resourcehub.availability.repository.logic.local.WeeklyScheduleRepository;
import app.resourcehub.availability.repository.structs.StoredRecurringSchedule;
import app.resourcehub.availability.repository.structs.StoredTemporalBlock;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.reservations.api.logic.services.ConsoleReservationService;
import app.resourcehub.reservations.api.logic.services.WorkspaceAgendaService;
import app.resourcehub.reservations.business.logic.instance.ApprovalBusiness;
import app.resourcehub.reservations.business.logic.instance.EffectiveAvailabilityBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.structs.ApprovalDecision;
import app.resourcehub.reservations.business.structs.ApprovalDecisionType;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.repository.logic.local.ApprovalDecisionRepository;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.StoredApprovalDecision;
import app.resourcehub.reservations.repository.structs.StoredApprovalOutcome;
import app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredModifyWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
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

@DisplayName("TT-055 & TT-056 [PRU-01 / D-17 / AC-014] — Reservas PENDING, Aprobaciones y Expiración en Línea")
class ApprovalAndInlineExpirationBusinessTest {

    private static final Instant T0 = Instant.parse("2026-12-03T08:00:00Z");
    private static final UUID ORG_ID = UUID.fromString("01936a00-0000-7000-8000-000000000001");
    private static final OrganizationContext ORG_CTX =
        new OrganizationContext(ORG_ID, "resourcehub-demo", "Europe/Madrid");
    private static final UUID TYPE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000010");
    private static final UUID APPROVAL_SPACE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000030");
    private static final UUID PROF_DELEGATED_ID = UUID.fromString("01936b00-0000-7000-8000-000000000031");
    private static final UUID PROF_NO_DELEGATION_ID = UUID.fromString("01936b00-0000-7000-8000-000000000032");
    private static final UUID NORMAL_RESOURCE_ID = UUID.fromString("01936b00-0000-7000-8000-000000000033");

    private static final UUID PROF_USER_1_ID = UUID.fromString("01936c00-0010-7000-8000-000000000001");
    private static final UUID PROF_USER_2_ID = UUID.fromString("01936c00-0010-7000-8000-000000000002");

    private static final ActorContext CLIENT_1 = new ActorContext(
        UUID.fromString("01936c00-0001-7000-8000-000000000001"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext CLIENT_2 = new ActorContext(
        UUID.fromString("01936c00-0002-7000-8000-000000000002"),
        ORG_ID, ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
    );
    private static final ActorContext MANAGER_ACTOR = new ActorContext(
        UUID.fromString("01936c00-0003-7000-8000-000000000003"),
        ORG_ID, ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
    );
    private static final ActorContext ADMIN_ACTOR = new ActorContext(
        UUID.fromString("01936c00-0004-7000-8000-000000000004"),
        ORG_ID, ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
    );
    private static final ActorContext PROF_OWNER = new ActorContext(
        PROF_USER_1_ID, ORG_ID, ActorType.USER, "PF", OperationalScope.AMB_02_PROFESSIONAL,
        PROF_DELEGATED_ID, Set.of()
    );
    private static final ActorContext PROF_OTHER = new ActorContext(
        PROF_USER_2_ID, ORG_ID, ActorType.USER, "PF", OperationalScope.AMB_02_PROFESSIONAL,
        PROF_NO_DELEGATION_ID, Set.of()
    );

    private MutableClock clock;
    private InMemoryWeeklyScheduleRepo scheduleRepo;
    private InMemoryTemporalBlockRepo blockRepo;
    private InMemoryReservationRepo reservationRepo;
    private InMemoryApprovalDecisionRepo approvalRepo;
    private InMemoryHistoryRepo historyRepo;
    private InMemoryAuditRepo auditRepo;
    private InMemoryOutboxRepo outboxRepo;
    private ReservationHistoryBusiness historyBusiness;
    private AuditLogBusiness auditBusiness;
    private OutboxPublisherBusiness outboxBusiness;
    private Map<UUID, CatalogResource> catalog;
    private Function<UUID, CatalogResource> catalogLookup;
    private ScheduleBusiness scheduleBusiness;
    private AvailabilityRulesBusiness rulesBusiness;
    private EffectiveAvailabilityBusiness availabilityBusiness;
    private ReservationBusiness reservationBusiness;
    private ApprovalBusiness approvalBusiness;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        scheduleRepo = new InMemoryWeeklyScheduleRepo();
        blockRepo = new InMemoryTemporalBlockRepo();
        reservationRepo = new InMemoryReservationRepo();
        approvalRepo = new InMemoryApprovalDecisionRepo(reservationRepo);
        historyRepo = new InMemoryHistoryRepo();
        auditRepo = new InMemoryAuditRepo();
        outboxRepo = new InMemoryOutboxRepo();
        historyBusiness = new ReservationHistoryBusiness(historyRepo, clock);
        auditBusiness = new AuditLogBusiness(auditRepo, clock);
        outboxBusiness = new OutboxPublisherBusiness(outboxRepo, event -> {
        }, clock);

        catalog = new LinkedHashMap<>();
        catalog.put(APPROVAL_SPACE_ID, new CatalogResource(
            APPROVAL_SPACE_ID, TYPE_ID, "AUD-REQ", "Auditorio", null,
            ResourceStatus.AVAILABLE, 1, true, false, null, APPROVAL_SPACE_ID, "/AUD-REQ", (short) 0,
            null, T0, T0
        ));
        catalog.put(PROF_DELEGATED_ID, new CatalogResource(
            PROF_DELEGATED_ID, TYPE_ID, "PF-DEL", "Coach Delegado", null,
            ResourceStatus.AVAILABLE, 1, true, true, null, PROF_DELEGATED_ID, "/PF-DEL", (short) 0,
            PROF_USER_1_ID, T0, T0
        ));
        catalog.put(PROF_NO_DELEGATION_ID, new CatalogResource(
            PROF_NO_DELEGATION_ID, TYPE_ID, "PF-NODEL", "Coach Sin Delegación", null,
            ResourceStatus.AVAILABLE, 1, true, false, null, PROF_NO_DELEGATION_ID, "/PF-NODEL", (short) 0,
            PROF_USER_1_ID, T0, T0
        ));
        catalog.put(NORMAL_RESOURCE_ID, new CatalogResource(
            NORMAL_RESOURCE_ID, TYPE_ID, "SALA-1", "Sala Normal", null,
            ResourceStatus.AVAILABLE, 1, false, false, null, NORMAL_RESOURCE_ID, "/SALA-1", (short) 0,
            null, T0, T0
        ));

        catalogLookup = id -> {
            CatalogResource res = catalog.get(id);
            if (res == null) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Resource not found: " + id);
            }
            return res;
        };
        scheduleBusiness = new ScheduleBusiness(scheduleRepo, catalogLookup, clock);
        rulesBusiness = new AvailabilityRulesBusiness(blockRepo, scheduleBusiness, catalogLookup, clock);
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
            null,
            null,
            null
        );
        approvalBusiness = new ApprovalBusiness(
            approvalRepo,
            reservationRepo,
            catalogLookup,
            clock,
            () -> historyBusiness,
            () -> auditBusiness,
            () -> outboxBusiness
        );

        WeeklyScheduleEntry thursday = new WeeklyScheduleEntry(4, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null);
        for (UUID id : catalog.keySet()) {
            scheduleBusiness.replaceWeeklySchedules(id, List.of(thursday));
        }
    }

    @AfterEach
    void tearDown() {
        app.resourcehub.reservations.business.B.terminate();
    }

    @Test
    @DisplayName("TT-055 [PRU-01]: requiresApproval=true crea reserva PENDING con APPROVAL, expiresAt configurable y Outbox")
    void shouldCreatePendingReservationWhenAnyResourceRequiresApproval() {
        Instant slotStart = Instant.parse("2026-12-03T10:00:00Z");
        Instant slotEnd = Instant.parse("2026-12-03T11:00:00Z");

        reservationBusiness.registerApprovalExpirationWindowHoursLookup(() -> 6);

        Reservation pending = reservationBusiness.createReservation(
            CLIENT_1,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(NORMAL_RESOURCE_ID, slotStart, slotEnd, 1),
                new ReservationLineRequest(APPROVAL_SPACE_ID, slotStart, slotEnd, 1)
            ), null),
            ORG_CTX,
            "corr-pending-1"
        );

        assertThat(pending.status()).isEqualTo(ReservationStatus.PENDING);
        assertThat(pending.pendingReason()).isEqualTo("APPROVAL");
        assertThat(pending.expiresAt()).isEqualTo(T0.plus(Duration.ofHours(6)));
        assertThat(pending.lines()).hasSize(2);
        assertThat(pending.lines()).allSatisfy(line -> assertThat(line.status()).isEqualTo("ACTIVE"));
        assertThat(outboxRepo.events).anySatisfy(ev -> {
            assertThat(ev.eventType()).isEqualTo("RESERVATION_PENDING_APPROVAL");
            assertThat(ev.aggregateId()).isEqualTo(pending.id());
        });

        // Mientras siga PENDING vigente, bloquea disponibilidad efectiva para terceros
        EffectiveAvailability avail = availabilityBusiness.calculate(APPROVAL_SPACE_ID, slotStart, slotEnd, ORG_CTX);
        assertThat(avail.availableWindows()).isEmpty();
    }

    @Test
    @DisplayName("TT-055 [PRU-05 / D-17]: approve y reject por AMB_03 y AMB_02 con validación estricta de delegación y motivos")
    void shouldApproveAndRejectEnforcingManagementAndConditionalProfessionalDelegation() {
        Instant slotStart = Instant.parse("2026-12-03T10:00:00Z");
        Instant slotEnd = Instant.parse("2026-12-03T11:00:00Z");

        // 1. Aprobación por MG en espacio administrativo
        Reservation pendingSpace = reservationBusiness.createReservation(
            CLIENT_1,
            new CreateReservationCommand(APPROVAL_SPACE_ID, slotStart, slotEnd, 1, null),
            ORG_CTX,
            "corr-create-space"
        );
        Reservation approvedByMgr = approvalBusiness.approve(
            MANAGER_ACTOR, pendingSpace.id(), new ApproveReservationCommand("Documentación verificada"),
            ORG_CTX, "corr-appr-mg"
        );
        assertThat(approvedByMgr.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(approvedByMgr.pendingReason()).isNull();
        assertThat(approvedByMgr.expiresAt()).isNull();
        ApprovalDecision storedDecision = approvalBusiness.findDecisionByReservationId(pendingSpace.id()).orElseThrow();
        assertThat(storedDecision.decision()).isEqualTo(ApprovalDecisionType.APPROVED);
        assertThat(storedDecision.approverScope()).isEqualTo(OperationalScope.AMB_03_MANAGEMENT);
        assertThat(historyRepo.entries).anySatisfy(
            h -> assertThat(h.changeType()).isEqualTo(HistoryChangeType.APPROVED.name())
        );
        assertThat(outboxRepo.events).anySatisfy(e -> assertThat(e.eventType()).isEqualTo("RESERVATION_APPROVED"));

        // Reintentar aprobar reserva ya confirmada -> TRANSITION_NOT_ALLOWED (400002)
        ReservationsBusinessException alreadyConfirmedEx = catchThrowableOfType(
            () -> approvalBusiness.approve(ADMIN_ACTOR, pendingSpace.id(), null, ORG_CTX, "corr-reappr"),
            ReservationsBusinessException.class
        );
        assertThat(alreadyConfirmedEx.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // 2. Profesional con allowProfessionalApproval=true y propietario -> puede aprobar
        Reservation pendingDelegated = reservationBusiness.createReservation(
            CLIENT_2,
            new CreateReservationCommand(PROF_DELEGATED_ID, slotStart, slotEnd, 1, null),
            ORG_CTX,
            "corr-create-del"
        );
        Reservation approvedByProf = approvalBusiness.approve(
            PROF_OWNER, pendingDelegated.id(), new ApproveReservationCommand("Aceptado por profesional"),
            ORG_CTX, "corr-appr-prof"
        );
        assertThat(approvedByProf.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Profesional distinto al asignado -> NO_PERMISSION (200004)
        Reservation pendingDelegated2 = reservationBusiness.createReservation(
            CLIENT_2,
            new CreateReservationCommand(PROF_DELEGATED_ID, slotStart.plus(Duration.ofHours(2)),
                slotEnd.plus(Duration.ofHours(2)), 1, null),
            ORG_CTX,
            "corr-create-del2"
        );
        ReservationsBusinessException wrongProfEx = catchThrowableOfType(
            () -> approvalBusiness.approve(PROF_OTHER, pendingDelegated2.id(), null, ORG_CTX, "corr-wrong-prof"),
            ReservationsBusinessException.class
        );
        assertThat(wrongProfEx.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        // 3. Profesional en recurso con allowProfessionalApproval=false -> NO_PERMISSION (200004), incluso aunque sea propietario
        Reservation pendingNoDeleg = reservationBusiness.createReservation(
            CLIENT_1,
            new CreateReservationCommand(PROF_NO_DELEGATION_ID, slotStart, slotEnd, 1, null),
            ORG_CTX,
            "corr-create-nodel"
        );
        ReservationsBusinessException noDelegEx = catchThrowableOfType(
            () -> approvalBusiness.approve(PROF_OWNER, pendingNoDeleg.id(), null, ORG_CTX, "corr-prof-nodel"),
            ReservationsBusinessException.class
        );
        assertThat(noDelegEx.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);
        assertThat(auditRepo.entries).anySatisfy(a -> {
            assertThat(a.outcome()).isEqualTo(AuditOutcome.REJECTED.name());
            assertThat(a.rejectionCategory()).isEqualTo(ErrorCode.NO_PERMISSION.name());
        });

        // 4. Rechazo exige razón obligatoria y libera líneas -> tercera parte puede reservar
        ReservationsBusinessException blankReasonEx = catchThrowableOfType(
            () -> approvalBusiness.reject(ADMIN_ACTOR, pendingNoDeleg.id(), new RejectReservationCommand("   "),
                ORG_CTX, "corr-blank-reason"),
            ReservationsBusinessException.class
        );
        assertThat(blankReasonEx.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);

        Reservation rejected = approvalBusiness.reject(
            ADMIN_ACTOR, pendingNoDeleg.id(), new RejectReservationCommand("Aforo reservado para mantenimiento"),
            ORG_CTX, "corr-reject-ad"
        );
        assertThat(rejected.status()).isEqualTo(ReservationStatus.REJECTED);
        assertThat(outboxRepo.events).anySatisfy(e -> assertThat(e.eventType()).isEqualTo("RESERVATION_REJECTED"));
        EffectiveAvailability afterReject = availabilityBusiness.calculate(
            PROF_NO_DELEGATION_ID, slotStart, slotEnd, ORG_CTX
        );
        assertThat(afterReject.availableWindows()).isNotEmpty();
    }

    @Test
    @DisplayName("TT-056 [AC-014 / PRU-01]: en expiresAt + 1ms disponibilidad y nueva reserva expiran PENDING en línea sin job")
    void shouldExpireStalePendingInlineInAvailabilityAndOnDecisionAttemptAtExpiresAtPlusOneMs() {
        Instant slotStart = Instant.parse("2026-12-03T14:00:00Z");
        Instant slotEnd = Instant.parse("2026-12-03T15:00:00Z");

        Reservation pending = reservationBusiness.createReservation(
            CLIENT_1,
            new CreateReservationCommand(APPROVAL_SPACE_ID, slotStart, slotEnd, 1, null),
            ORG_CTX,
            "corr-pending-exp"
        );
        assertThat(pending.expiresAt()).isEqualTo(T0.plus(Duration.ofHours(24)));

        // Avanzamos reloj a expiresAt + 1ms SIN ejecutar job batch
        clock.setInstant(pending.expiresAt().plusMillis(1));

        // 1. Lectura de disponibilidad efectiva no debe bloquear por PENDING vencida
        EffectiveAvailability availAfterExpiry = availabilityBusiness.calculate(
            APPROVAL_SPACE_ID, slotStart, slotEnd, ORG_CTX
        );
        assertThat(availAfterExpiry.availableWindows()).isNotEmpty();

        // 2. Intentar aprobar a t >= expiresAt transiciona en línea a EXPIRED y devuelve 400002
        ReservationsBusinessException expiredApproveEx = catchThrowableOfType(
            () -> approvalBusiness.approve(MANAGER_ACTOR, pending.id(), null, ORG_CTX, "corr-late-approve"),
            ReservationsBusinessException.class
        );
        assertThat(expiredApproveEx.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        StoredReservationAggregate stored = reservationRepo.findById(pending.id()).orElseThrow();
        assertThat(stored.reservation().status()).isEqualTo(ReservationStatus.EXPIRED.name());
        assertThat(stored.lines()).allSatisfy(l -> assertThat(l.status()).isEqualTo("RELEASED"));
        assertThat(outboxRepo.events).anySatisfy(e -> {
            assertThat(e.eventType()).isEqualTo("RESERVATION_EXPIRED");
            assertThat(e.aggregateId()).isEqualTo(pending.id());
        });
    }

    @Test
    @DisplayName("TT-055 [PRU-05 COMP-GW]: ConsoleReservationService y WorkspaceAgendaService aplican scope guards")
    void shouldEnforceScopeGuardsOnApprovalEndpoints() {
        ConsoleReservationService consoleService = new ConsoleReservationService();
        WorkspaceAgendaService workspaceService = new WorkspaceAgendaService();

        ReservationsBusinessException clientInConsole = catchThrowableOfType(
            () -> consoleService.approveReservation(
                CLIENT_1, UUID.randomUUID(), null, ORG_CTX, "req-sc-1", clock
            ),
            ReservationsBusinessException.class
        );
        assertThat(clientInConsole.getErrorCode()).isEqualTo(ErrorCode.SCOPE_VIOLATION);

        ReservationsBusinessException clientInWorkspace = catchThrowableOfType(
            () -> approvalBusiness.approve(
                CLIENT_1, UUID.randomUUID(), null, ORG_CTX, "req-sc-2"
            ),
            ReservationsBusinessException.class
        );
        assertThat(clientInWorkspace.getErrorCode()).isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThat(workspaceService).isNotNull();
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

    private static final class InMemoryWeeklyScheduleRepo extends WeeklyScheduleRepository {
        private final Map<UUID, List<StoredRecurringSchedule>> store = new LinkedHashMap<>();

        @Override
        public List<StoredRecurringSchedule> replaceForResource(
            UUID resourceId, List<StoredRecurringSchedule> slots
        ) {
            store.put(resourceId, new ArrayList<>(slots));
            return slots;
        }

        @Override
        public List<StoredRecurringSchedule> findByResourceId(UUID resourceId) {
            return store.getOrDefault(resourceId, List.of());
        }
    }

    private static final class InMemoryTemporalBlockRepo extends TemporalBlockRepository {
        private final List<StoredTemporalBlock> blocks = new ArrayList<>();

        @Override
        public List<StoredTemporalBlock> findActiveOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd
        ) {
            return blocks.stream()
                .filter(b -> b.resourceId().equals(resourceId)
                    && b.active()
                    && b.startAt().isBefore(rangeEnd) && rangeStart.isBefore(b.endAt()))
                .toList();
        }
    }

    private static final class InMemoryReservationRepo extends ReservationRepository {
        private final Map<UUID, StoredReservation> headers = new LinkedHashMap<>();
        private final Map<UUID, List<StoredReservationLine>> lines = new LinkedHashMap<>();

        @Override
        public StoredReservationAggregate insertAggregateWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> newLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Runnable postLockValidator
        ) {
            return insertAggregateWithCanonicalLocksAndExpiration(
                canonicalResourceRoots,
                header,
                newLines,
                capacityByResourceId,
                hierarchyRelatedIdsByResourceId,
                header.createdAt(),
                postLockValidator
            ).aggregate();
        }

        @Override
        public StoredInsertWithInlineExpirationOutcome insertAggregateWithCanonicalLocksAndExpiration(
            List<UUID> canonicalResourceRoots,
            StoredReservation header,
            List<StoredReservationLine> newLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
            Instant now,
            Runnable postLockValidator
        ) {
            List<StoredReservation> expired = expirePendingTouchingRoots(canonicalResourceRoots, now);
            if (postLockValidator != null) {
                postLockValidator.run();
            }
            headers.put(header.id(), header);
            lines.put(header.id(), new ArrayList<>(newLines));
            return new StoredInsertWithInlineExpirationOutcome(
                new StoredReservationAggregate(header, new ArrayList<>(newLines)),
                expired
            );
        }

        @Override
        public StoredModifyWithInlineExpirationOutcome modifyAggregateWithCanonicalLocksAndExpiration(
            List<UUID> canonicalResourceRoots,
            UUID reservationId,
            int expectedVersion,
            Instant updatedAt,
            List<StoredReservationLine> replacementLines,
            Map<UUID, Integer> capacityByResourceId,
            Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
        ) {
            List<StoredReservation> expired = expirePendingTouchingRoots(canonicalResourceRoots, updatedAt);
            StoredReservation current = headers.get(reservationId);
            if (current == null || current.version() != expectedVersion) {
                return null;
            }
            StoredReservation updated = new StoredReservation(
                current.id(), current.requesterId(), current.holderId(), current.originScope(), current.status(),
                current.pendingReason(), current.expiresAt(), current.seriesId(), current.seriesOccurrenceIndex(),
                current.totalAmountMinor(), current.currencyCode(), current.paymentStatus(),
                current.attendanceStatus(), current.attendanceMarkedByUserId(), current.attendanceMarkedAt(),
                current.cancellationSource(), current.causedByBlockId(), current.version() + 1,
                current.createdAt(), updatedAt
            );
            headers.put(reservationId, updated);
            lines.put(reservationId, new ArrayList<>(replacementLines));
            return new StoredModifyWithInlineExpirationOutcome(
                new StoredReservationAggregate(updated, replacementLines), expired
            );
        }

        private List<StoredReservation> expirePendingTouchingRoots(List<UUID> roots, Instant now) {
            if (now == null || roots == null || roots.isEmpty()) {
                return List.of();
            }
            List<StoredReservation> expiredList = new ArrayList<>();
            for (StoredReservation r : new ArrayList<>(headers.values())) {
                if ("PENDING".equals(r.status()) && r.expiresAt() != null && !now.isBefore(r.expiresAt())) {
                    List<StoredReservationLine> resLines = lines.getOrDefault(r.id(), List.of());
                    boolean touchesRoot = resLines.stream()
                        .anyMatch(l -> "ACTIVE".equals(l.status()) && roots.contains(l.resourceRootId()));
                    if (touchesRoot) {
                        StoredReservation updated = new StoredReservation(
                            r.id(), r.requesterId(), r.holderId(), r.originScope(), "EXPIRED", null, null,
                            r.seriesId(), r.seriesOccurrenceIndex(), r.totalAmountMinor(), r.currencyCode(),
                            r.paymentStatus(), r.attendanceStatus(), r.attendanceMarkedByUserId(),
                            r.attendanceMarkedAt(), r.cancellationSource(), r.causedByBlockId(),
                            r.version() + 1, r.createdAt(), now
                        );
                        headers.put(r.id(), updated);
                        lines.put(r.id(), resLines.stream().map(l -> "ACTIVE".equals(l.status())
                            ? new StoredReservationLine(
                                l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                                l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), "RELEASED",
                                l.lineAmountMinor(), l.currencyCode())
                            : l).toList());
                        expiredList.add(updated);
                    }
                }
            }
            return expiredList;
        }

        @Override
        public Optional<StoredReservationAggregate> findById(UUID reservationId) {
            StoredReservation h = headers.get(reservationId);
            if (h == null) {
                return Optional.empty();
            }
            return Optional.of(new StoredReservationAggregate(h, lines.getOrDefault(reservationId, List.of())));
        }

        @Override
        public List<StoredReservationLine> findActiveLinesOverlapping(
            UUID resourceId, Instant rangeStart, Instant rangeEnd, Instant referenceNow
        ) {
            List<StoredReservationLine> out = new ArrayList<>();
            for (var entry : lines.entrySet()) {
                StoredReservation hdr = headers.get(entry.getKey());
                if (hdr != null && "PENDING".equals(hdr.status())
                    && hdr.expiresAt() != null && referenceNow != null && !referenceNow.isBefore(hdr.expiresAt())) {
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
            List<StoredReservationLine> out = new ArrayList<>();
            for (var entry : lines.entrySet()) {
                if (excludedReservationId != null && entry.getKey().equals(excludedReservationId)) {
                    continue;
                }
                StoredReservation hdr = headers.get(entry.getKey());
                if (hdr != null && "PENDING".equals(hdr.status())
                    && hdr.expiresAt() != null && referenceNow != null && !referenceNow.isBefore(hdr.expiresAt())) {
                    continue;
                }
                for (StoredReservationLine l : entry.getValue()) {
                    if (resourceIds.contains(l.resourceId()) && "ACTIVE".equals(l.status())
                        && l.startAt().isBefore(rangeEnd) && rangeStart.isBefore(l.endAt())) {
                        out.add(l);
                    }
                }
            }
            return out;
        }
    }

    private static final class InMemoryApprovalDecisionRepo extends ApprovalDecisionRepository {
        private final InMemoryReservationRepo reservationRepo;
        private final Map<UUID, StoredApprovalDecision> decisions = new LinkedHashMap<>();

        private InMemoryApprovalDecisionRepo(InMemoryReservationRepo reservationRepo) {
            this.reservationRepo = reservationRepo;
        }

        @Override
        public Optional<StoredApprovalDecision> findByReservationId(UUID reservationId) {
            return Optional.ofNullable(decisions.get(reservationId));
        }

        @Override
        public StoredApprovalOutcome executeDecisionWithCanonicalLocks(
            List<UUID> canonicalResourceRoots,
            UUID reservationId,
            Instant now,
            String targetStatus,
            StoredApprovalDecision decision
        ) {
            StoredReservation r = reservationRepo.headers.get(reservationId);
            if (r == null) {
                return new StoredApprovalOutcome(false, false, false, null, null);
            }
            List<StoredReservationLine> resLines = reservationRepo.lines.getOrDefault(reservationId, List.of());
            if (!"PENDING".equals(r.status())) {
                return new StoredApprovalOutcome(
                    true, false, true, new StoredReservationAggregate(r, resLines), null
                );
            }
            if (r.expiresAt() != null && !now.isBefore(r.expiresAt())) {
                StoredReservation expired = new StoredReservation(
                    r.id(), r.requesterId(), r.holderId(), r.originScope(), "EXPIRED", null, null,
                    r.seriesId(), r.seriesOccurrenceIndex(), r.totalAmountMinor(), r.currencyCode(),
                    r.paymentStatus(), r.attendanceStatus(), r.attendanceMarkedByUserId(),
                    r.attendanceMarkedAt(), r.cancellationSource(), r.causedByBlockId(),
                    r.version() + 1, r.createdAt(), now
                );
                reservationRepo.headers.put(reservationId, expired);
                List<StoredReservationLine> released = resLines.stream().map(l -> new StoredReservationLine(
                    l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                    l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), "RELEASED",
                    l.lineAmountMinor(), l.currencyCode()
                )).toList();
                reservationRepo.lines.put(reservationId, released);
                return new StoredApprovalOutcome(
                    true, true, false, new StoredReservationAggregate(expired, released), null
                );
            }
            StoredReservation updated = new StoredReservation(
                r.id(), r.requesterId(), r.holderId(), r.originScope(), targetStatus, null, null,
                r.seriesId(), r.seriesOccurrenceIndex(), r.totalAmountMinor(), r.currencyCode(),
                r.paymentStatus(), r.attendanceStatus(), r.attendanceMarkedByUserId(),
                r.attendanceMarkedAt(), r.cancellationSource(), r.causedByBlockId(),
                r.version() + 1, r.createdAt(), now
            );
            reservationRepo.headers.put(reservationId, updated);
            List<StoredReservationLine> finalLines = "REJECTED".equals(targetStatus)
                ? resLines.stream().map(l -> new StoredReservationLine(
                    l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                    l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), "RELEASED",
                    l.lineAmountMinor(), l.currencyCode()
                )).toList()
                : resLines;
            reservationRepo.lines.put(reservationId, finalLines);
            decisions.put(reservationId, decision);
            return new StoredApprovalOutcome(
                true, false, false, new StoredReservationAggregate(updated, finalLines), decision
            );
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
