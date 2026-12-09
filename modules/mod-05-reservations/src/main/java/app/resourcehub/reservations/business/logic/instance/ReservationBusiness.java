package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.access.business.logic.instance.AuthorizationBusiness;
import app.resourcehub.access.business.structs.AccessBusinessException;
import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.logic.instance.ScheduleBusiness;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.business.structs.PublishDomainEventCommand;
import app.resourcehub.policies.business.logic.instance.PolicyEvaluationBusiness;
import app.resourcehub.policies.business.structs.PoliciesBusinessException;
import app.resourcehub.policies.business.structs.PolicyBookingDecision;
import app.resourcehub.policies.business.structs.PolicyEvaluationTargetLine;
import app.resourcehub.reservations.business.structs.BackOfficeReservation;
import app.resourcehub.reservations.business.structs.BackOfficeReservationPage;
import app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.ProfessionalSessionCancelResult;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.ReservationLineError;
import app.resourcehub.reservations.business.structs.ReservationLineItem;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationPage;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.SessionCancelledNotification;
import app.resourcehub.reservations.business.utils.ReservationCapacityUtils;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredCancelledTransition;
import app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredModifyWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.shared.business.structs.SharedDomainException;
import app.resourcehub.shared.business.structs.TimeInterval;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import app.resourcehub.traceability.business.structs.RecordAuditCommand;
import app.resourcehub.traceability.business.structs.RecordHistoryCommand;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.IntSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;

public class ReservationBusiness {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int DEFAULT_APPROVAL_WINDOW_HOURS = 24;
    private static final AuthorizationBusiness DEFAULT_AUTHZ = new AuthorizationBusiness();
    private static final String DEFAULT_CURRENCY = "EUR";
    private static final String LINE_STATUS_ACTIVE = "ACTIVE";
    private static final String PAYMENT_SIN_CARGO = "SIN_CARGO";
    private static final String CANCELLATION_HOLDER = "HOLDER";
    private static final String CANCELLATION_MANAGEMENT = "MANAGEMENT";
    private static final String CANCELLATION_PROFESSIONAL_SESSION = "PROFESSIONAL_SESSION";
    private static final String TARGET_ENTITY_RESERVATION = "RESERVATION";
    private static final String OP_RESERVATION_CREATE = "RESERVATION_CREATE";
    private static final String OP_RESERVATION_MODIFY = "RESERVATION_MODIFY";
    private static final String OP_RESERVATION_CANCEL = "RESERVATION_CANCEL";
    private static final String OP_SESSION_CANCEL = "WORKSPACE_SESSION_CANCEL";

    private final ReservationRepository reservationRepository;
    private final Supplier<ScheduleBusiness> scheduleBusinessSupplier;
    private final Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private final Supplier<ReservationHistoryBusiness> historyBusinessSupplier;
    private final Supplier<AuditLogBusiness> auditBusinessSupplier;
    private final Supplier<OutboxPublisherBusiness> outboxBusinessSupplier;
    private final Function<UUID, ResourceNature> resourceNatureLookup;
    private final Predicate<UUID> holderActiveChecker;
    private final Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver;
    private final Consumer<SessionCancelledNotification> sessionCancelledListener;
    private volatile Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup;
    private volatile IntSupplier approvalExpirationWindowHoursLookup = () -> DEFAULT_APPROVAL_WINDOW_HOURS;
    private volatile Supplier<PolicyEvaluationBusiness> policyEvaluationSupplier = () -> null;
    private volatile Function<UUID, String> holderRoleLookup = id -> "US";

    public ReservationBusiness(
        ReservationRepository reservationRepository,
        Supplier<ScheduleBusiness> scheduleBusinessSupplier,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock
    ) {
        this(
            reservationRepository,
            scheduleBusinessSupplier,
            rulesBusinessSupplier,
            resourceLookup,
            clock,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public ReservationBusiness(
        ReservationRepository reservationRepository,
        Supplier<ScheduleBusiness> scheduleBusinessSupplier,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier
    ) {
        this(
            reservationRepository,
            scheduleBusinessSupplier,
            rulesBusinessSupplier,
            resourceLookup,
            clock,
            historyBusinessSupplier,
            auditBusinessSupplier,
            null,
            null,
            null,
            null
        );
    }

    public ReservationBusiness(
        ReservationRepository reservationRepository,
        Supplier<ScheduleBusiness> scheduleBusinessSupplier,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver
    ) {
        this(
            reservationRepository,
            scheduleBusinessSupplier,
            rulesBusinessSupplier,
            resourceLookup,
            clock,
            historyBusinessSupplier,
            auditBusinessSupplier,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            null
        );
    }

    public ReservationBusiness(
        ReservationRepository reservationRepository,
        Supplier<ScheduleBusiness> scheduleBusinessSupplier,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        Consumer<SessionCancelledNotification> sessionCancelledListener
    ) {
        this(
            reservationRepository,
            scheduleBusinessSupplier,
            rulesBusinessSupplier,
            resourceLookup,
            clock,
            historyBusinessSupplier,
            auditBusinessSupplier,
            null,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener
        );
    }

    public ReservationBusiness(
        ReservationRepository reservationRepository,
        Supplier<ScheduleBusiness> scheduleBusinessSupplier,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier,
        Supplier<OutboxPublisherBusiness> outboxBusinessSupplier,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        Consumer<SessionCancelledNotification> sessionCancelledListener
    ) {
        if (reservationRepository == null) {
            throw new IllegalArgumentException("reservationRepository must not be null");
        }
        if (scheduleBusinessSupplier == null) {
            throw new IllegalArgumentException("scheduleBusinessSupplier must not be null");
        }
        if (rulesBusinessSupplier == null) {
            throw new IllegalArgumentException("rulesBusinessSupplier must not be null");
        }
        if (resourceLookup == null) {
            throw new IllegalArgumentException("resourceLookup must not be null");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.reservationRepository = reservationRepository;
        this.scheduleBusinessSupplier = scheduleBusinessSupplier;
        this.rulesBusinessSupplier = rulesBusinessSupplier;
        this.resourceLookup = resourceLookup;
        this.clock = clock;
        this.historyBusinessSupplier = historyBusinessSupplier != null ? historyBusinessSupplier : () -> null;
        this.auditBusinessSupplier = auditBusinessSupplier != null ? auditBusinessSupplier : () -> null;
        this.outboxBusinessSupplier = outboxBusinessSupplier != null ? outboxBusinessSupplier : () -> null;
        this.resourceNatureLookup = resourceNatureLookup;
        this.holderActiveChecker = holderActiveChecker != null ? holderActiveChecker : id -> true;
        this.actorSummaryResolver = actorSummaryResolver != null ? actorSummaryResolver : ids -> Map.of();
        this.sessionCancelledListener = sessionCancelledListener != null ? sessionCancelledListener : n -> {
        };
    }

    public void registerApprovalExpirationWindowHoursLookup(IntSupplier lookup) {
        this.approvalExpirationWindowHoursLookup = lookup != null ? lookup : () -> DEFAULT_APPROVAL_WINDOW_HOURS;
    }

    public void registerHierarchyFamilyLookup(
        Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup
    ) {
        this.hierarchyFamilyLookup = hierarchyFamilyLookup;
    }

    public void registerPolicyEvaluationSupplier(Supplier<PolicyEvaluationBusiness> supplier) {
        this.policyEvaluationSupplier = supplier != null ? supplier : () -> null;
    }

    public void registerHolderRoleLookup(Function<UUID, String> lookup) {
        this.holderRoleLookup = lookup != null ? lookup : id -> "US";
    }

    public Reservation createReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext
    ) {
        return createReservation(actor, command, orgContext, null);
    }

    public Reservation createReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        UUID holderId = actor != null ? actor.userId() : null;
        try {
            Reservation created = executeCreateReservation(actor, command, orgContext, effectiveCorrelationId);
            String afterJson = buildNonPiiSnapshotJson(created);
            appendHistory(
                HistoryChangeType.CREATED,
                null,
                created.status().name(),
                actor,
                created.holderId(),
                null,
                afterJson,
                effectiveCorrelationId
            );
            if (created.status() == ReservationStatus.PENDING) {
                publishOutboxEvent(
                    orgContext, created.id(), "RESERVATION_PENDING_APPROVAL", afterJson, effectiveCorrelationId
                );
            }
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_RESERVATION_CREATE,
                created.id(),
                actor,
                created.holderId(),
                afterJson
            );
            return created;
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, OP_RESERVATION_CREATE, null, actor, holderId, ex);
            throw ex;
        }
    }

    public Reservation createAssistedReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        UUID targetHolderId = command != null ? command.requestedHolderId() : null;
        try {
            Reservation created = executeCreateAssistedReservation(actor, command, orgContext, effectiveCorrelationId);
            String afterJson = buildNonPiiSnapshotJson(created);
            appendHistory(
                HistoryChangeType.CREATED,
                null,
                created.status().name(),
                actor,
                created.holderId(),
                null,
                afterJson,
                effectiveCorrelationId
            );
            if (created.status() == ReservationStatus.PENDING) {
                publishOutboxEvent(
                    orgContext, created.id(), "RESERVATION_PENDING_APPROVAL", afterJson, effectiveCorrelationId
                );
            }
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_RESERVATION_CREATE,
                created.id(),
                actor,
                created.holderId(),
                afterJson
            );
            return created;
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, OP_RESERVATION_CREATE, null, actor, targetHolderId, ex);
            throw ex;
        }
    }

    public BackOfficeReservationPage listConsoleReservations(
        ActorContext actor,
        UUID holderFilter,
        int page,
        int size
    ) {
        try {
            authorization().assertConsoleOperation(actor, false);
        } catch (AccessBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Pagination parameters must satisfy page >= 1 and 1 <= size <= 100"
            );
        }
        int offset = (page - 1) * size;
        long totalItems = reservationRepository.countAllByOptionalHolderId(holderFilter);
        if (totalItems == 0L) {
            return new BackOfficeReservationPage(List.of(), page, size, 0L, 0);
        }
        List<Reservation> reservations = reservationRepository
            .findAllAggregatesByOptionalHolderId(holderFilter, size, offset)
            .stream()
            .map(ReservationBusiness::mapToDomain)
            .toList();
        Set<UUID> actorIds = new HashSet<>();
        for (Reservation reservation : reservations) {
            actorIds.add(reservation.requesterId());
            actorIds.add(reservation.holderId());
        }
        Map<UUID, ReservationActorSummary> summaries = safeResolveActorSummaries(Set.copyOf(actorIds));
        List<BackOfficeReservation> items = reservations.stream()
            .map(res -> new BackOfficeReservation(
                res,
                summaryOrFallback(res.requesterId(), summaries),
                summaryOrFallback(res.holderId(), summaries)
            ))
            .toList();
        int totalPages = (int) ((totalItems + size - 1) / size);
        return new BackOfficeReservationPage(items, page, size, totalItems, totalPages);
    }

    private Reservation executeCreateAssistedReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
        if (command == null
            || command.requestedHolderId() == null
            || orgContext == null
            || command.effectiveLines().isEmpty()) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "command, resourceId, requestedHolderId and orgContext must not be null"
            );
        }
        UUID holderId = command.requestedHolderId();
        if (!holderActiveChecker.test(holderId)) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Target holder user does not exist or is not ACTIVE"
            );
        }
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, holderId);
        return persistCompositeReservation(
            actor,
            holderId,
            OperationalScope.AMB_03_MANAGEMENT,
            command.effectiveLines(),
            !command.lines().isEmpty(),
            orgContext,
            correlationId
        );
    }

    private Reservation executeCreateReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
        if (command == null || orgContext == null || command.effectiveLines().isEmpty()) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "command, resourceId and orgContext must not be null"
            );
        }
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, command.requestedHolderId());
        return persistCompositeReservation(
            actor,
            actor.userId(),
            OperationalScope.AMB_01_CLIENT,
            command.effectiveLines(),
            !command.lines().isEmpty(),
            orgContext,
            correlationId
        );
    }

    private Reservation persistCompositeReservation(
        ActorContext actor,
        UUID holderId,
        OperationalScope originScope,
        List<ReservationLineRequest> requests,
        boolean reportLineErrors,
        OrganizationContext orgContext,
        String correlationId
    ) {
        UUID requesterId = actor.userId();
        UUID reservationId = UuidV7Utils.generate();
        List<StoredReservationLine> builtLines = new ArrayList<>(requests.size());
        List<UUID> canonicalRootKeys = new ArrayList<>(requests.size());
        Map<UUID, Integer> capacityByResourceId = new LinkedHashMap<>();
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId = new LinkedHashMap<>();
        validateAndBuildCompositeLines(
            actor,
            requests,
            reportLineErrors,
            reservationId,
            null,
            orgContext,
            builtLines,
            canonicalRootKeys,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId
        );

        PolicyBookingDecision policyDecision = evaluateBookingPolicies(holderId, builtLines, null);
        boolean requiresApproval = policyDecision.requiresApproval();
        for (StoredReservationLine line : builtLines) {
            if (resourceLookup.apply(line.resourceId()).requiresApproval()) {
                requiresApproval = true;
                break;
            }
        }

        Instant now = clock.instant();
        String initialStatus = requiresApproval
            ? ReservationStatus.PENDING.name()
            : ReservationStatus.CONFIRMED.name();
        String pendingReason = requiresApproval ? "APPROVAL" : null;
        Instant expiresAt = requiresApproval
            ? now.plus(Math.max(1, approvalExpirationWindowHoursLookup.getAsInt()), ChronoUnit.HOURS)
            : null;

        StoredReservation header = new StoredReservation(
            reservationId,
            requesterId,
            holderId,
            originScope.name(),
            initialStatus,
            pendingReason,
            expiresAt,
            null,
            null,
            0L,
            DEFAULT_CURRENCY,
            PAYMENT_SIN_CARGO,
            null,
            null,
            null,
            null,
            null,
            1,
            now,
            now
        );

        StoredInsertWithInlineExpirationOutcome outcome;
        try {
            outcome = reservationRepository.insertAggregateWithCanonicalLocksAndExpiration(
                canonicalRootKeys,
                header,
                builtLines,
                capacityByResourceId,
                hierarchyRelatedIdsByResourceId,
                now,
                () -> {
                    for (int i = 0; i < builtLines.size(); i++) {
                        StoredReservationLine line = builtLines.get(i);
                        try {
                            validateSlotBookable(
                                resolveHierarchyFamily(line.resourceId()),
                                new TimeInterval(line.startAt(), line.endAt()),
                                orgContext
                            );
                        } catch (SharedDomainException domainEx) {
                            List<ReservationLineError> lineErr = reportLineErrors
                                ? List.of(new ReservationLineError(i, domainEx.getErrorCode(), domainEx.getMessage()))
                                : List.of();
                            throw new ReservationsBusinessException(
                                domainEx.getErrorCode(), domainEx.getMessage(), lineErr
                            );
                        }
                    }
                }
            );
        } catch (ReservationsRepositoryException ex) {
            if (ex.isCapacityExceeded()) {
                List<ReservationLineError> capacityError = reportLineErrors && ex.getConflictLineIndex() != null
                    ? List.of(new ReservationLineError(
                        ex.getConflictLineIndex(),
                        ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                        "Requested units exceed remaining resource capacity"
                    ))
                    : List.of();
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                    "Requested units exceed remaining resource capacity",
                    capacityError
                );
            }
            if ("23P01".equals(ex.getSqlState())) {
                List<ReservationLineError> conflictLine = reportLineErrors && ex.getConflictLineIndex() != null
                    ? List.of(new ReservationLineError(
                        ex.getConflictLineIndex(),
                        ErrorCode.BOOKING_CONFLICT,
                        "Requested interval conflicts with an existing active reservation"
                    ))
                    : List.of();
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CONFLICT,
                    "Requested interval conflicts with an existing active reservation",
                    conflictLine
                );
            }
            throw ex;
        }
        recordInlineExpirations(outcome.expiredReservations(), orgContext, correlationId);
        return mapToDomain(outcome.aggregate());
    }

    public Reservation modifyReservation(
        ActorContext actor,
        UUID reservationId,
        ModifyReservationCommand command,
        OrganizationContext orgContext
    ) {
        return modifyReservation(actor, reservationId, command, orgContext, null);
    }

    public Reservation modifyReservation(
        ActorContext actor,
        UUID reservationId,
        ModifyReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        UUID holderId = actor != null ? actor.userId() : null;
        AtomicReference<Reservation> beforeRef = new AtomicReference<>();
        try {
            Reservation modified = executeModifyReservation(
                actor, reservationId, command, orgContext, effectiveCorrelationId, beforeRef
            );
            Reservation before = beforeRef.get();
            String beforeJson = buildNonPiiSnapshotJson(before);
            String afterJson = buildNonPiiSnapshotJson(modified);
            appendHistory(
                HistoryChangeType.MODIFIED,
                before.status().name(),
                modified.status().name(),
                actor,
                modified.holderId(),
                beforeJson,
                afterJson,
                effectiveCorrelationId
            );
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_RESERVATION_MODIFY,
                modified.id(),
                actor,
                modified.holderId(),
                afterJson
            );
            return modified;
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, OP_RESERVATION_MODIFY, reservationId, actor, holderId, ex);
            throw ex;
        }
    }

    private Reservation executeModifyReservation(
        ActorContext actor,
        UUID reservationId,
        ModifyReservationCommand command,
        OrganizationContext orgContext,
        String correlationId,
        AtomicReference<Reservation> beforeRef
    ) {
        if (actor != null && actor.operationalScope() == OperationalScope.AMB_03_MANAGEMENT) {
            assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
        } else {
            assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
        }
        if (reservationId == null
            || command == null
            || orgContext == null
            || command.effectiveLines().isEmpty()) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "reservationId, command, resourceId and orgContext must not be null"
            );
        }

        StoredReservationAggregate existing = reservationRepository.findById(reservationId)
            .orElseThrow(() -> new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found"));
        if (actor.operationalScope() == OperationalScope.AMB_01_CLIENT
            && !existing.reservation().holderId().equals(actor.userId())) {
            if ("AD".equals(actor.actorRole()) || "MG".equals(actor.actorRole())) {
                assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, existing.reservation().holderId());
            }
            throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found");
        }
        if (actor.operationalScope() == OperationalScope.AMB_03_MANAGEMENT) {
            assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, existing.reservation().holderId());
        }
        beforeRef.set(mapToDomain(existing));
        ReservationStatus currentStatus = ReservationStatus.valueOf(existing.reservation().status());
        if (!isModifiableStatus(currentStatus)) {
            throw new ReservationsBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Reservation status does not allow modification: " + currentStatus
            );
        }

        boolean reportLineErrors = !command.lines().isEmpty();
        List<StoredReservationLine> replacementLines = new ArrayList<>(command.effectiveLines().size());
        List<UUID> combinedRoots = new ArrayList<>(command.effectiveLines().size());
        Map<UUID, Integer> capacityByResourceId = new LinkedHashMap<>();
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId = new LinkedHashMap<>();
        validateAndBuildCompositeLines(
            actor,
            command.effectiveLines(),
            reportLineErrors,
            reservationId,
            reservationId,
            orgContext,
            replacementLines,
            combinedRoots,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId
        );

        for (StoredReservationLine existingLine : existing.lines()) {
            combinedRoots.add(existingLine.resourceRootId());
        }
        evaluateBookingPolicies(existing.reservation().holderId(), replacementLines, reservationId);

        try {
            StoredModifyWithInlineExpirationOutcome outcome =
                reservationRepository.modifyAggregateWithCanonicalLocksAndExpiration(
                    combinedRoots,
                    reservationId,
                    existing.reservation().version(),
                    clock.instant(),
                    replacementLines,
                    capacityByResourceId,
                    hierarchyRelatedIdsByResourceId
                );
            if (outcome == null || outcome.aggregate() == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Concurrent modification detected on reservation version"
                );
            }
            recordInlineExpirations(outcome.expiredReservations(), orgContext, correlationId);
            return mapToDomain(outcome.aggregate());
        } catch (ReservationsRepositoryException ex) {
            if (ex.isCapacityExceeded()) {
                List<ReservationLineError> capacityError = reportLineErrors && ex.getConflictLineIndex() != null
                    ? List.of(new ReservationLineError(
                        ex.getConflictLineIndex(),
                        ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                        "Requested units exceed remaining resource capacity"
                    ))
                    : List.of();
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                    "Requested units exceed remaining resource capacity",
                    capacityError
                );
            }
            if ("23P01".equals(ex.getSqlState())) {
                List<ReservationLineError> conflictLine = reportLineErrors && ex.getConflictLineIndex() != null
                    ? List.of(new ReservationLineError(
                        ex.getConflictLineIndex(),
                        ErrorCode.BOOKING_CONFLICT,
                        "Target interval conflicts with another active reservation"
                    ))
                    : List.of();
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CONFLICT,
                    "Target interval conflicts with another active reservation",
                    conflictLine
                );
            }
            throw ex;
        }
    }

    public Reservation cancelReservation(ActorContext actor, UUID reservationId) {
        return cancelReservation(actor, reservationId, null);
    }

    public Reservation cancelReservation(ActorContext actor, UUID reservationId, String correlationId) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        AtomicReference<UUID> holderRef = new AtomicReference<>(actor != null ? actor.userId() : null);
        AtomicReference<Reservation> beforeRef = new AtomicReference<>();
        try {
            Reservation cancelled = executeCancelReservation(actor, reservationId, holderRef, beforeRef);
            Reservation before = beforeRef.get();
            String beforeJson = buildNonPiiSnapshotJson(before);
            String afterJson = buildNonPiiSnapshotJson(cancelled);
            appendHistory(
                HistoryChangeType.CANCELLED,
                before.status().name(),
                cancelled.status().name(),
                actor,
                cancelled.holderId(),
                beforeJson,
                afterJson,
                effectiveCorrelationId
            );
            if (actor != null && actor.organizationId() != null) {
                publishOutboxEvent(
                    new OrganizationContext(actor.organizationId(), "org", "UTC"),
                    cancelled.id(),
                    "RESERVATION_CANCELLED",
                    afterJson,
                    effectiveCorrelationId
                );
            }
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_RESERVATION_CANCEL,
                cancelled.id(),
                actor,
                cancelled.holderId(),
                afterJson
            );
            return cancelled;
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(
                effectiveCorrelationId,
                OP_RESERVATION_CANCEL,
                reservationId,
                actor,
                holderRef.get(),
                ex
            );
            throw ex;
        }
    }

    private Reservation executeCancelReservation(
        ActorContext actor,
        UUID reservationId,
        AtomicReference<UUID> holderRef,
        AtomicReference<Reservation> beforeRef
    ) {
        if (actor == null) {
            throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        String cancellationSource = resolveCancellationSource(actor);
        if (reservationId == null) {
            throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "reservationId must not be null");
        }

        StoredReservationAggregate existing = reservationRepository.findById(reservationId)
            .orElseThrow(() -> new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found"));
        if (actor.operationalScope() == OperationalScope.AMB_01_CLIENT
            && !existing.reservation().holderId().equals(actor.userId())) {
            if ("AD".equals(actor.actorRole()) || "MG".equals(actor.actorRole())) {
                assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, existing.reservation().holderId());
            }
            throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found");
        }
        if (actor.operationalScope() == OperationalScope.AMB_03_MANAGEMENT) {
            assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, existing.reservation().holderId());
        }
        holderRef.set(existing.reservation().holderId());
        beforeRef.set(mapToDomain(existing));
        ReservationStatus currentStatus = ReservationStatus.valueOf(existing.reservation().status());
        if (!isModifiableStatus(currentStatus)) {
            throw new ReservationsBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Reservation status does not allow cancellation: " + currentStatus
            );
        }
        if (actor.operationalScope() == OperationalScope.AMB_01_CLIENT) {
            evaluateCancellationPolicies(existing.reservation().holderId(), existing.lines());
        }

        reservationRepository.updateStatus(
            reservationId,
            ReservationStatus.CANCELLED.name(),
            null,
            null,
            cancellationSource,
            null,
            existing.reservation().version(),
            clock.instant()
        ).orElseThrow(() -> new ReservationsBusinessException(
            ErrorCode.TRANSITION_NOT_ALLOWED,
            "Concurrent modification detected while cancelling reservation"
        ));

        StoredReservationAggregate cancelled = reservationRepository.findById(reservationId)
            .orElseThrow(() -> new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found"));
        return mapToDomain(cancelled);
    }

    public ReservationPage listOwnReservations(ActorContext actor, int page, int size) {
        requireClientScope(actor);
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Pagination parameters must satisfy page >= 1 and 1 <= size <= 100"
            );
        }
        int offset = (page - 1) * size;
        long totalItems = reservationRepository.countByHolderId(actor.userId());
        List<Reservation> items = totalItems == 0
            ? List.of()
            : reservationRepository.findAggregatesByHolderId(actor.userId(), size, offset).stream()
                .map(ReservationBusiness::mapToDomain)
                .toList();
        int totalPages = totalItems == 0 ? 0 : (int) ((totalItems + size - 1) / size);
        return new ReservationPage(items, page, size, totalItems, totalPages);
    }

    public Reservation getOwnReservation(ActorContext actor, UUID reservationId) {
        requireClientScope(actor);
        if (reservationId == null) {
            throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "reservationId must not be null");
        }
        StoredReservationAggregate aggregate = reservationRepository.findById(reservationId)
            .orElseThrow(() -> new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found"));
        if (!aggregate.reservation().holderId().equals(actor.userId())) {
            throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found");
        }
        return mapToDomain(aggregate);
    }

    public app.resourcehub.reservations.business.structs.ProfessionalAgenda getOwnProfessionalAgenda(
        ActorContext actor,
        Instant from,
        Instant to
    ) {
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_02_PROFESSIONAL, null);
        if ((from == null) != (to == null) || (from != null && !from.isBefore(to))) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Both from and to must be null or satisfy from < to"
            );
        }
        CatalogResource linkedResource = resourceLookup.apply(actor.linkedPersonResourceId());
        if (linkedResource.status() != ResourceStatus.AVAILABLE) {
            throw new ReservationsBusinessException(
                ErrorCode.SCOPE_VIOLATION,
                "Linked PERSON resource is not AVAILABLE"
            );
        }
        List<app.resourcehub.reservations.business.structs.AgendaSessionItem> items = reservationRepository
            .findActiveAgendaLinesByResource(linkedResource.id(), from, to)
            .stream()
            .map(entry -> new app.resourcehub.reservations.business.structs.AgendaSessionItem(
                entry.reservation().id(),
                entry.line().id(),
                entry.line().lineNumber(),
                ReservationStatus.valueOf(entry.reservation().status()),
                entry.reservation().attendanceStatus(),
                entry.reservation().holderId(),
                entry.reservation().requesterId(),
                entry.line().startAt(),
                entry.line().endAt(),
                entry.line().requestedUnits()
            ))
            .toList();
        return new app.resourcehub.reservations.business.structs.ProfessionalAgenda(
            linkedResource.id(),
            linkedResource.code(),
            linkedResource.name(),
            from,
            to,
            items
        );
    }

    public void assertWorkspaceSessionAccess(ActorContext actor, UUID targetPersonResourceId) {
        try {
            authorization().assertWorkspaceResourceAccess(actor, targetPersonResourceId);
        } catch (AccessBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    public ProfessionalSessionCancelResult cancelProfessionalSession(
        ActorContext actor,
        CancelProfessionalSessionCommand command,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        UUID targetResourceId = command != null ? command.resourceId() : null;
        try {
            assertWorkspaceSessionAccess(actor, targetResourceId);
            if (command == null
                || command.resourceId() == null
                || command.sessionStartAt() == null
                || command.sessionEndAt() == null
                || !command.sessionStartAt().isBefore(command.sessionEndAt())) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "resourceId, sessionStartAt and sessionEndAt must be non-null with sessionStartAt < sessionEndAt"
                );
            }
            CatalogResource linkedResource = resourceLookup.apply(command.resourceId());
            if (linkedResource.status() != ResourceStatus.AVAILABLE) {
                throw new ReservationsBusinessException(
                    ErrorCode.SCOPE_VIOLATION,
                    "Linked PERSON resource is not AVAILABLE"
                );
            }

            List<StoredCancelledTransition> transitions = reservationRepository
                .cancelReservationsByPersonSessionWithCanonicalLock(
                    linkedResource.id(),
                    command.sessionStartAt(),
                    command.sessionEndAt(),
                    CANCELLATION_PROFESSIONAL_SESSION,
                    clock.instant()
                );

            List<UUID> cancelledIds = new ArrayList<>(transitions.size());
            Map<UUID, UUID> holderToReservation = new LinkedHashMap<>();
            for (StoredCancelledTransition transition : transitions) {
                Reservation before = mapToDomain(transition.before());
                Reservation after = mapToDomain(transition.after());
                String beforeJson = buildNonPiiSnapshotJson(before);
                String afterJson = buildNonPiiSnapshotJson(after);
                appendHistory(
                    HistoryChangeType.CANCELLED,
                    before.status().name(),
                    after.status().name(),
                    actor,
                    after.holderId(),
                    beforeJson,
                    afterJson,
                    effectiveCorrelationId
                );
                if (actor != null && actor.organizationId() != null) {
                    publishOutboxEvent(
                        new OrganizationContext(actor.organizationId(), "org", "UTC"),
                        after.id(),
                        "RESERVATION_CANCELLED",
                        afterJson,
                        effectiveCorrelationId
                    );
                }
                recordAcceptedAudit(
                    effectiveCorrelationId,
                    OP_SESSION_CANCEL,
                    after.id(),
                    actor,
                    after.holderId(),
                    afterJson
                );
                cancelledIds.add(after.id());
                holderToReservation.putIfAbsent(after.holderId(), after.id());
            }

            if (transitions.isEmpty()) {
                String emptyJson = "{\"sessionResourceId\":\"" + linkedResource.id()
                    + "\",\"cancelledReservationsCount\":0}";
                recordAcceptedAudit(
                    effectiveCorrelationId,
                    OP_SESSION_CANCEL,
                    linkedResource.id(),
                    actor,
                    actor.userId(),
                    emptyJson
                );
            }

            int emitted = 0;
            for (Map.Entry<UUID, UUID> entry : holderToReservation.entrySet()) {
                sessionCancelledListener.accept(new SessionCancelledNotification(
                    entry.getValue(),
                    entry.getKey(),
                    linkedResource.id(),
                    command.sessionStartAt(),
                    command.sessionEndAt(),
                    command.reason()
                ));
                emitted++;
            }

            return new ProfessionalSessionCancelResult(
                linkedResource.id(),
                command.sessionStartAt(),
                command.sessionEndAt(),
                cancelledIds.size(),
                cancelledIds,
                List.copyOf(holderToReservation.keySet()),
                emitted
            );
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(
                effectiveCorrelationId,
                OP_SESSION_CANCEL,
                targetResourceId,
                actor,
                actor != null ? actor.userId() : null,
                ex
            );
            throw ex;
        }
    }

    private void validateAndBuildCompositeLines(
        ActorContext actor,
        List<ReservationLineRequest> requests,
        boolean reportLineErrors,
        UUID reservationId,
        UUID excludeOverlapReservationId,
        OrganizationContext orgContext,
        List<StoredReservationLine> outLines,
        List<UUID> outRootKeys,
        Map<UUID, Integer> outCapacityByResourceId,
        Map<UUID, List<UUID>> outHierarchyRelatedIdsByResourceId
    ) {
        List<ReservationLineError> errors = new ArrayList<>();

        for (int i = 0; i < requests.size(); i++) {
            ReservationLineRequest req = requests.get(i);
            if (req == null || req.resourceId() == null) {
                errors.add(new ReservationLineError(
                    i,
                    ErrorCode.VALIDATION_FAILED,
                    "Line must specify a non-null resourceId"
                ));
                continue;
            }
            int units = req.requestedUnits() == null ? 1 : req.requestedUnits();
            if (units < 1) {
                errors.add(new ReservationLineError(
                    i,
                    ErrorCode.VALIDATION_FAILED,
                    "requestedUnits must be at least 1"
                ));
                continue;
            }
            try {
                TimeInterval slot = new TimeInterval(req.startAt(), req.endAt());
                ResourceHierarchyFamily family = resolveHierarchyFamily(req.resourceId());
                CatalogResource resource = family.target();
                assertResourceNatureAllowed(actor, resource.id());
                validateSlotBookable(family, slot, orgContext);

                if (units > resource.capacity()) {
                    errors.add(new ReservationLineError(
                        i,
                        ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                        "Requested units exceed resource capacity"
                    ));
                    continue;
                }

                List<UUID> relatedIds = family.relatedIds();
                if (!relatedIds.isEmpty()) {
                    boolean intraHierarchyConflict = false;
                    for (StoredReservationLine prior : outLines) {
                        if (relatedIds.contains(prior.resourceId())
                            && prior.startAt().isBefore(slot.endAt())
                            && slot.startAt().isBefore(prior.endAt())) {
                            errors.add(new ReservationLineError(
                                i,
                                ErrorCode.BOOKING_CONFLICT,
                                "Line conflicts with parent/child resource in the same reservation"
                            ));
                            intraHierarchyConflict = true;
                            break;
                        }
                    }
                    if (intraHierarchyConflict) {
                        continue;
                    }
                    Instant referenceNow = clock.instant();
                    List<StoredReservationLine> hierarchyOverlaps = reservationRepository
                        .findActiveLinesOverlappingForResources(
                            relatedIds, slot.startAt(), slot.endAt(), excludeOverlapReservationId, referenceNow
                        );
                    if (!hierarchyOverlaps.isEmpty()) {
                        errors.add(new ReservationLineError(
                            i,
                            ErrorCode.BOOKING_CONFLICT,
                            "Requested interval conflicts with an ancestor or descendant active reservation"
                        ));
                        continue;
                    }
                }

                List<StoredReservationLine> priorOverlaps = new ArrayList<>();
                for (StoredReservationLine prior : outLines) {
                    if (prior.resourceId().equals(resource.id())
                        && prior.startAt().isBefore(slot.endAt())
                        && slot.startAt().isBefore(prior.endAt())) {
                        priorOverlaps.add(prior);
                    }
                }
                if (resource.capacity() == 1 && !priorOverlaps.isEmpty()) {
                    errors.add(new ReservationLineError(
                        i,
                        ErrorCode.BOOKING_CONFLICT,
                        "Line conflicts with another line in the same reservation"
                    ));
                    continue;
                }

                Instant referenceNow = clock.instant();
                List<StoredReservationLine> dbOverlaps = excludeOverlapReservationId == null
                    ? reservationRepository.findActiveLinesOverlapping(
                        resource.id(), slot.startAt(), slot.endAt(), referenceNow
                    )
                    : reservationRepository.findActiveLinesOverlappingExcludingReservation(
                        resource.id(), slot.startAt(), slot.endAt(), excludeOverlapReservationId, referenceNow
                    );
                if (resource.capacity() == 1) {
                    if (!dbOverlaps.isEmpty()) {
                        errors.add(new ReservationLineError(
                            i,
                            ErrorCode.BOOKING_CONFLICT,
                            "Requested interval conflicts with an existing active reservation"
                        ));
                        continue;
                    }
                } else {
                    List<StoredReservationLine> combinedOverlaps = new ArrayList<>(
                        dbOverlaps.size() + priorOverlaps.size()
                    );
                    combinedOverlaps.addAll(dbOverlaps);
                    combinedOverlaps.addAll(priorOverlaps);
                    int peak = ReservationCapacityUtils.peakOccupiedUnits(
                        combinedOverlaps, slot.startAt(), slot.endAt()
                    );
                    if (peak + units > resource.capacity()) {
                        errors.add(new ReservationLineError(
                            i,
                            ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                            "Requested units exceed remaining resource capacity"
                        ));
                        continue;
                    }
                }

                boolean exclusive = resource.capacity() == 1;
                outCapacityByResourceId.put(resource.id(), resource.capacity());
                if (!relatedIds.isEmpty()) {
                    outHierarchyRelatedIdsByResourceId.put(resource.id(), relatedIds);
                }
                outRootKeys.add(resource.rootId());
                outLines.add(new StoredReservationLine(
                    UuidV7Utils.generate(),
                    reservationId,
                    (short) (i + 1),
                    resource.id(),
                    resource.rootId(),
                    slot.startAt(),
                    slot.endAt(),
                    units,
                    exclusive,
                    LINE_STATUS_ACTIVE,
                    0L,
                    DEFAULT_CURRENCY
                ));
            } catch (SharedDomainException ex) {
                errors.add(new ReservationLineError(i, ex.getErrorCode(), ex.getMessage()));
            }
        }

        if (!errors.isEmpty()) {
            ErrorCode primaryCode = errors.getFirst().errorCode();
            String message = errors.size() == 1
                ? errors.getFirst().message()
                : "Composite reservation validation failed on " + errors.size() + " lines";
            throw new ReservationsBusinessException(
                primaryCode,
                message,
                reportLineErrors ? errors : List.of()
            );
        }
    }

    void validateSlotBookable(
        ResourceHierarchyFamily family,
        TimeInterval slot,
        OrganizationContext orgContext
    ) {
        CatalogResource resource = family.target();
        // Nivel 1 D-5: recurso habilitado (propaga DISABLED desde ancestros RN-CAT-002/004)
        if (isSelfOrAncestorDisabled(family)) {
            throw new ReservationsBusinessException(
                ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE,
                "Resource is not AVAILABLE for booking: " + resource.id()
            );
        }

        // Niveles 4 y 3 D-5: cobertura completa dentro del horario recurrente + excepciones IANA
        List<TimeInterval> scheduleWindows = rulesBusinessSupplier.get()
            .evaluateScheduleWithExceptions(resource.id(), slot, orgContext);
        if (!isCoveredByWindows(scheduleWindows, slot)) {
            throw new ReservationsBusinessException(
                ErrorCode.AVAILABILITY_OUTSIDE_HOURS,
                "Requested interval falls outside recurring weekly schedules"
            );
        }

        // Nivel 2 D-5: ausencia de bloqueos temporales activos solapados (incluye ancestros/descendientes)
        if (rulesBusinessSupplier.get().hasActiveBlockOverlapping(resource.id(), slot)) {
            throw new ReservationsBusinessException(
                ErrorCode.AVAILABILITY_RESOURCE_BLOCKED,
                "Resource has an active temporal block in the requested interval"
            );
        }
    }

    ResourceHierarchyFamily resolveHierarchyFamily(UUID resourceId) {
        Function<UUID, ResourceHierarchyFamily> lookup = hierarchyFamilyLookup;
        if (lookup != null) {
            ResourceHierarchyFamily family = lookup.apply(resourceId);
            if (family != null) {
                return family;
            }
        }
        return new ResourceHierarchyFamily(resourceLookup.apply(resourceId), List.of(), List.of());
    }

    Instant computeApprovalExpiresAt(Instant now) {
        return now.plus(Math.max(1, approvalExpirationWindowHoursLookup.getAsInt()), ChronoUnit.HOURS);
    }

    boolean isHolderActive(UUID holderId) {
        return holderActiveChecker.test(holderId);
    }

    private static boolean isSelfOrAncestorDisabled(ResourceHierarchyFamily family) {
        if (family.target().status() != ResourceStatus.AVAILABLE) {
            return true;
        }
        for (CatalogResource ancestor : family.ancestors()) {
            if (ancestor.status() != ResourceStatus.AVAILABLE) {
                return true;
            }
        }
        return false;
    }

    static String resolveCancellationSource(ActorContext actor) {
        if (actor.operationalScope() == OperationalScope.AMB_01_CLIENT) {
            return CANCELLATION_HOLDER;
        }
        if (actor.operationalScope() == OperationalScope.AMB_03_MANAGEMENT
            && ("AD".equals(actor.actorRole()) || "MG".equals(actor.actorRole()))) {
            return CANCELLATION_MANAGEMENT;
        }
        throw new ReservationsBusinessException(
            ErrorCode.SCOPE_VIOLATION,
            "Operational scope not authorized to cancel reservations"
        );
    }

    private static boolean isModifiableStatus(ReservationStatus status) {
        return status == ReservationStatus.CONFIRMED || status == ReservationStatus.PENDING;
    }

    private static void requireClientScope(ActorContext actor) {
        assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
    }

    static void assertDomainScopeAndHolder(
        ActorContext actor,
        OperationalScope requiredScope,
        UUID targetHolderId
    ) {
        try {
            authorization().assertScopeAndHolder(actor, requiredScope, targetHolderId);
        } catch (AccessBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    private static AuthorizationBusiness authorization() {
        return app.resourcehub.access.business.B.isInitialized()
            ? app.resourcehub.access.business.B.authorization()
            : DEFAULT_AUTHZ;
    }

    void assertResourceNatureAllowed(ActorContext actor, UUID resourceId) {
        if (resourceNatureLookup == null) {
            return;
        }
        ResourceNature nature = resourceNatureLookup.apply(resourceId);
        try {
            authorization().assertCanBookNature(actor, nature);
        } catch (AccessBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    private Map<UUID, ReservationActorSummary> safeResolveActorSummaries(Set<UUID> actorIds) {
        Map<UUID, ReservationActorSummary> resolved = actorSummaryResolver.apply(actorIds);
        return resolved != null ? resolved : Map.of();
    }

    private static ReservationActorSummary summaryOrFallback(
        UUID userId,
        Map<UUID, ReservationActorSummary> summaries
    ) {
        ReservationActorSummary summary = summaries.get(userId);
        return summary != null
            ? summary
            : new ReservationActorSummary(userId, "Usuario no disponible", false);
    }

    private static boolean isCoveredByWindows(List<TimeInterval> windows, TimeInterval target) {
        for (TimeInterval window : windows) {
            if (!window.startAt().isAfter(target.startAt()) && !window.endAt().isBefore(target.endAt())) {
                return true;
            }
        }
        return false;
    }

    static Reservation mapToDomain(StoredReservationAggregate aggregate) {
        StoredReservation header = aggregate.reservation();
        List<ReservationLineItem> lines = aggregate.lines().stream()
            .map(ReservationBusiness::mapLineToDomain)
            .toList();
        return new Reservation(
            header.id(),
            header.requesterId(),
            header.holderId(),
            OperationalScope.valueOf(header.originScope()),
            ReservationStatus.valueOf(header.status()),
            header.pendingReason(),
            header.expiresAt(),
            header.totalAmountMinor(),
            header.currencyCode(),
            header.paymentStatus(),
            header.attendanceStatus(),
            header.version(),
            header.createdAt(),
            header.updatedAt(),
            lines
        );
    }

    private static ReservationLineItem mapLineToDomain(StoredReservationLine line) {
        return new ReservationLineItem(
            line.id(),
            line.reservationId(),
            line.lineNumber(),
            line.resourceId(),
            line.resourceRootId(),
            line.startAt(),
            line.endAt(),
            line.requestedUnits(),
            line.exclusive(),
            line.status(),
            line.lineAmountMinor(),
            line.currencyCode()
        );
    }

    void appendHistory(
        HistoryChangeType changeType,
        String previousStatus,
        String newStatus,
        ActorContext actor,
        UUID holderId,
        String snapshotBeforeJson,
        String snapshotAfterJson,
        String correlationId
    ) {
        ReservationHistoryBusiness historyBusiness = historyBusinessSupplier.get();
        if (historyBusiness == null) {
            return;
        }
        historyBusiness.appendHistoryInCurrentTx(new RecordHistoryCommand(
            extractReservationId(snapshotAfterJson),
            changeType,
            previousStatus,
            newStatus,
            actor.actorType(),
            actor.userId(),
            holderId,
            actor.operationalScope(),
            snapshotBeforeJson,
            snapshotAfterJson,
            correlationId
        ));
    }

    void recordInlineExpirations(
        List<StoredReservation> expiredReservations,
        OrganizationContext orgContext,
        String correlationId
    ) {
        if (expiredReservations == null || expiredReservations.isEmpty()) {
            return;
        }
        ReservationHistoryBusiness historyBusiness = historyBusinessSupplier.get();
        for (StoredReservation expired : expiredReservations) {
            String afterJson = "{\"id\":\"" + expired.id()
                + "\",\"status\":\"EXPIRED\",\"version\":" + expired.version()
                + ",\"holderId\":\"" + expired.holderId() + "\"}";
            if (historyBusiness != null) {
                historyBusiness.appendHistoryInCurrentTx(new RecordHistoryCommand(
                    expired.id(),
                    HistoryChangeType.EXPIRED,
                    ReservationStatus.PENDING.name(),
                    ReservationStatus.EXPIRED.name(),
                    ActorType.SYSTEM,
                    null,
                    expired.holderId(),
                    OperationalScope.SYSTEM,
                    null,
                    afterJson,
                    correlationId
                ));
            }
            publishOutboxEvent(orgContext, expired.id(), "RESERVATION_EXPIRED", afterJson, correlationId);
        }
    }

    void publishOutboxEvent(
        OrganizationContext orgContext,
        UUID reservationId,
        String eventType,
        String payloadJson,
        String correlationId
    ) {
        publishOutboxAggregateEvent(orgContext, TARGET_ENTITY_RESERVATION, reservationId, eventType,
            payloadJson, correlationId);
    }

    void publishOutboxAggregateEvent(
        OrganizationContext orgContext,
        String aggregateType,
        UUID aggregateId,
        String eventType,
        String payloadJson,
        String correlationId
    ) {
        OutboxPublisherBusiness outboxBusiness = outboxBusinessSupplier.get();
        if (outboxBusiness == null || orgContext == null || orgContext.organizationId() == null) {
            return;
        }
        outboxBusiness.publishInCurrentTx(new PublishDomainEventCommand(
            orgContext.organizationId(),
            aggregateType,
            aggregateId,
            eventType,
            1,
            payloadJson,
            correlationId
        ));
    }

    void recordAcceptedAudit(
        String correlationId,
        String operationCode,
        UUID reservationId,
        ActorContext actor,
        UUID holderId,
        String detailsJson
    ) {
        AuditLogBusiness auditBusiness = auditBusinessSupplier.get();
        if (auditBusiness == null) {
            return;
        }
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            TARGET_ENTITY_RESERVATION,
            reservationId,
            actor.actorType(),
            actor.userId(),
            holderId,
            actor.actorRole(),
            actor.operationalScope(),
            AuditOutcome.ACCEPTED,
            null,
            null,
            detailsJson
        ));
    }

    void recordRejectedAudit(
        String correlationId,
        String operationCode,
        UUID reservationId,
        ActorContext actor,
        UUID holderId,
        ReservationsBusinessException ex
    ) {
        if (actor == null || actor.actorType() == ActorType.PLATFORM_ADMIN) {
            return;
        }
        AuditLogBusiness auditBusiness = auditBusinessSupplier.get();
        if (auditBusiness == null) {
            return;
        }
        String detailsJson = "{\"operation\":\"" + escapeJson(operationCode)
            + "\",\"errorCode\":\"" + escapeJson(ex.getErrorCode().name())
            + "\",\"message\":\"" + escapeJson(ex.getMessage()) + "\"}";
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            TARGET_ENTITY_RESERVATION,
            reservationId,
            actor.actorType(),
            actor.userId(),
            holderId,
            actor.actorRole(),
            actor.operationalScope(),
            AuditOutcome.REJECTED,
            ex.getErrorCode().name(),
            ex.getPolicyId() != null ? ex.getPolicyId().toString() : ex.getErrorCode().name(),
            detailsJson
        ));
    }

    private static UUID extractReservationId(String snapshotJson) {
        int prefixIndex = snapshotJson.indexOf("\"reservationId\":\"");
        int start = prefixIndex + 17;
        int end = snapshotJson.indexOf('"', start);
        return UUID.fromString(snapshotJson.substring(start, end));
    }

    static String buildNonPiiSnapshotJson(Reservation reservation) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"reservationId\":\"").append(reservation.id()).append('"')
            .append(",\"status\":\"").append(reservation.status().name()).append('"')
            .append(",\"version\":").append(reservation.version())
            .append(",\"totalAmountMinor\":").append(reservation.totalAmountMinor())
            .append(",\"currencyCode\":\"").append(escapeJson(reservation.currencyCode())).append('"')
            .append(",\"lines\":[");
        List<ReservationLineItem> lines = reservation.lines();
        for (int i = 0; i < lines.size(); i++) {
            ReservationLineItem line = lines.get(i);
            if (i > 0) {
                sb.append(',');
            }
            sb.append("{\"lineNumber\":").append(line.lineNumber())
                .append(",\"resourceId\":\"").append(line.resourceId()).append('"')
                .append(",\"startAt\":\"").append(line.startAt()).append('"')
                .append(",\"endAt\":\"").append(line.endAt()).append('"')
                .append(",\"status\":\"").append(escapeJson(line.status())).append("\"}");
        }
        sb.append("]}");
        return sb.toString();
    }

    static String resolveCorrelationId(String correlationId) {
        return (correlationId == null || correlationId.isBlank())
            ? UuidV7Utils.generate().toString()
            : correlationId.trim();
    }

    private static String escapeJson(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char ch = value.charAt(i);
            if (ch == '"' || ch == '\\') {
                sb.append('\\').append(ch);
            } else if (ch == '\n') {
                sb.append("\\n");
            } else if (ch == '\r') {
                sb.append("\\r");
            } else if (ch == '\t') {
                sb.append("\\t");
            } else {
                sb.append(ch);
            }
        }
        return sb.toString();
    }

    private PolicyBookingDecision evaluateBookingPolicies(
        UUID holderId,
        List<StoredReservationLine> lines,
        UUID excludeReservationId
    ) {
        PolicyEvaluationBusiness policyBusiness = policyEvaluationSupplier.get();
        if (policyBusiness == null || lines == null || lines.isEmpty()) {
            return PolicyBookingDecision.NONE;
        }
        String holderRole = holderRoleLookup.apply(holderId);
        List<PolicyEvaluationTargetLine> targetLines = toPolicyLines(lines);
        try {
            return policyBusiness.evaluateBooking(holderId, holderRole, targetLines, excludeReservationId);
        } catch (PoliciesBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage(), ex.getPolicyId());
        }
    }

    private void evaluateCancellationPolicies(UUID holderId, List<StoredReservationLine> lines) {
        PolicyEvaluationBusiness policyBusiness = policyEvaluationSupplier.get();
        if (policyBusiness == null || lines == null || lines.isEmpty()) {
            return;
        }
        String holderRole = holderRoleLookup.apply(holderId);
        List<PolicyEvaluationTargetLine> targetLines = toPolicyLines(lines);
        try {
            policyBusiness.evaluateCancellation(holderId, holderRole, targetLines);
        } catch (PoliciesBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage(), ex.getPolicyId());
        }
    }

    private List<PolicyEvaluationTargetLine> toPolicyLines(List<StoredReservationLine> lines) {
        List<PolicyEvaluationTargetLine> targets = new ArrayList<>(lines.size());
        for (StoredReservationLine line : lines) {
            CatalogResource descriptor = resourceLookup.apply(line.resourceId());
            UUID resourceTypeId = descriptor != null ? descriptor.resourceTypeId() : null;
            targets.add(new PolicyEvaluationTargetLine(
                line.resourceId(),
                resourceTypeId,
                new TimeInterval(line.startAt(), line.endAt()),
                line.requestedUnits()
            ));
        }
        return targets;
    }
}
