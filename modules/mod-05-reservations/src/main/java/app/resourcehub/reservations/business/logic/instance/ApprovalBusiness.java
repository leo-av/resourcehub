package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.business.structs.PublishDomainEventCommand;
import app.resourcehub.reservations.business.structs.ApprovalDecision;
import app.resourcehub.reservations.business.structs.ApprovalDecisionType;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineItem;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.repository.logic.local.ApprovalDecisionRepository;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.StoredApprovalDecision;
import app.resourcehub.reservations.repository.structs.StoredApprovalOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import app.resourcehub.traceability.business.structs.RecordAuditCommand;
import app.resourcehub.traceability.business.structs.RecordHistoryCommand;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Supplier;

public class ApprovalBusiness {

    private static final int MAX_REASON_LENGTH = 500;
    private static final String TARGET_ENTITY_RESERVATION = "RESERVATION";
    private static final String OP_APPROVE = "RESERVATION_APPROVE";
    private static final String OP_REJECT = "RESERVATION_REJECT";

    private final ApprovalDecisionRepository approvalDecisionRepository;
    private final ReservationRepository reservationRepository;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private final Supplier<ReservationHistoryBusiness> historyBusinessSupplier;
    private final Supplier<AuditLogBusiness> auditBusinessSupplier;
    private final Supplier<OutboxPublisherBusiness> outboxBusinessSupplier;

    public ApprovalBusiness(
        ApprovalDecisionRepository approvalDecisionRepository,
        ReservationRepository reservationRepository,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock
    ) {
        this(
            approvalDecisionRepository,
            reservationRepository,
            resourceLookup,
            clock,
            null,
            null,
            null
        );
    }

    public ApprovalBusiness(
        ApprovalDecisionRepository approvalDecisionRepository,
        ReservationRepository reservationRepository,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier,
        Supplier<OutboxPublisherBusiness> outboxBusinessSupplier
    ) {
        if (approvalDecisionRepository == null || reservationRepository == null || resourceLookup == null) {
            throw new IllegalArgumentException(
                "approvalDecisionRepository, reservationRepository and resourceLookup must not be null"
            );
        }
        this.approvalDecisionRepository = approvalDecisionRepository;
        this.reservationRepository = reservationRepository;
        this.resourceLookup = resourceLookup;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.historyBusinessSupplier = historyBusinessSupplier != null ? historyBusinessSupplier : () -> null;
        this.auditBusinessSupplier = auditBusinessSupplier != null ? auditBusinessSupplier : () -> null;
        this.outboxBusinessSupplier = outboxBusinessSupplier != null ? outboxBusinessSupplier : () -> null;
    }

    public Reservation approve(
        ActorContext actor,
        UUID reservationId,
        ApproveReservationCommand command,
        OrganizationContext orgContext
    ) {
        return approve(actor, reservationId, command, orgContext, null);
    }

    public Reservation approve(
        ActorContext actor,
        UUID reservationId,
        ApproveReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String rawReason = command != null ? command.reason() : null;
        if (rawReason != null && rawReason.trim().length() > MAX_REASON_LENGTH) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Approval reason must not exceed 500 characters"
            );
        }
        String normalizedReason = (rawReason == null || rawReason.isBlank()) ? null : rawReason.trim();
        return processDecision(
            actor,
            reservationId,
            normalizedReason,
            orgContext,
            correlationId,
            ApprovalDecisionType.APPROVED,
            OP_APPROVE
        );
    }

    public Reservation reject(
        ActorContext actor,
        UUID reservationId,
        RejectReservationCommand command,
        OrganizationContext orgContext
    ) {
        return reject(actor, reservationId, command, orgContext, null);
    }

    public Reservation reject(
        ActorContext actor,
        UUID reservationId,
        RejectReservationCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        if (command == null || command.reason() == null || command.reason().isBlank()) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Rejection reason is mandatory"
            );
        }
        String normalizedReason = command.reason().trim();
        if (normalizedReason.length() > MAX_REASON_LENGTH) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Rejection reason must not exceed 500 characters"
            );
        }
        return processDecision(
            actor,
            reservationId,
            normalizedReason,
            orgContext,
            correlationId,
            ApprovalDecisionType.REJECTED,
            OP_REJECT
        );
    }

    public Optional<ApprovalDecision> findDecisionByReservationId(UUID reservationId) {
        if (reservationId == null) {
            return Optional.empty();
        }
        return approvalDecisionRepository.findByReservationId(reservationId).map(d -> new ApprovalDecision(
            d.id(),
            d.reservationId(),
            d.approverUserId(),
            OperationalScope.valueOf(d.approverScope()),
            ApprovalDecisionType.valueOf(d.decision()),
            d.reason(),
            d.decidedAt()
        ));
    }

    private Reservation processDecision(
        ActorContext actor,
        UUID reservationId,
        String normalizedReason,
        OrganizationContext orgContext,
        String correlationId,
        ApprovalDecisionType decisionType,
        String operationCode
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        AtomicReference<UUID> holderRef = new AtomicReference<>(actor != null ? actor.userId() : null);
        try {
            assertActorScopeAndRole(actor);
            if (reservationId == null) {
                throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "reservationId must not be null");
            }

            StoredReservationAggregate current = reservationRepository.findById(reservationId)
                .orElseThrow(() -> new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found"));
            holderRef.set(current.reservation().holderId());

            if (actor.operationalScope() == OperationalScope.AMB_02_PROFESSIONAL) {
                assertProfessionalDelegationAllowed(actor, current.lines());
            }

            List<UUID> rootKeys = new ArrayList<>(current.lines().size());
            for (StoredReservationLine line : current.lines()) {
                rootKeys.add(line.resourceRootId());
            }

            Instant now = clock.instant();
            String targetStatus = decisionType == ApprovalDecisionType.APPROVED
                ? ReservationStatus.CONFIRMED.name()
                : ReservationStatus.REJECTED.name();
            StoredApprovalDecision storedDecision = new StoredApprovalDecision(
                UuidV7Utils.generate(),
                reservationId,
                actor.userId(),
                actor.operationalScope().name(),
                decisionType.name(),
                normalizedReason,
                now
            );

            StoredApprovalOutcome outcome = approvalDecisionRepository.executeDecisionWithCanonicalLocks(
                rootKeys,
                reservationId,
                now,
                targetStatus,
                storedDecision
            );
            if (!outcome.found()) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Reservation not found");
            }
            if (outcome.expiredInline()) {
                Reservation expiredDomain = mapToDomain(outcome.aggregate());
                String expiredJson = buildNonPiiSnapshotJson(expiredDomain);
                appendHistory(
                    HistoryChangeType.EXPIRED,
                    ReservationStatus.PENDING.name(),
                    ReservationStatus.EXPIRED.name(),
                    ActorType.SYSTEM,
                    null,
                    expiredDomain.holderId(),
                    OperationalScope.SYSTEM,
                    buildNonPiiSnapshotJson(mapToDomain(current)),
                    expiredJson,
                    effectiveCorrelationId
                );
                publishOutboxEvent(
                    orgContext,
                    expiredDomain.id(),
                    "RESERVATION_EXPIRED",
                    expiredJson,
                    effectiveCorrelationId
                );
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Reservation approval window has expired"
                );
            }
            if (outcome.statusMismatch()) {
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Reservation status does not allow approval decision: "
                        + outcome.aggregate().reservation().status()
                );
            }

            Reservation beforeDomain = mapToDomain(current);
            Reservation afterDomain = mapToDomain(outcome.aggregate());
            String beforeJson = buildNonPiiSnapshotJson(beforeDomain);
            String afterJson = buildNonPiiSnapshotJson(afterDomain);
            HistoryChangeType changeType = decisionType == ApprovalDecisionType.APPROVED
                ? HistoryChangeType.APPROVED
                : HistoryChangeType.REJECTED;
            String eventType = decisionType == ApprovalDecisionType.APPROVED
                ? "RESERVATION_APPROVED"
                : "RESERVATION_REJECTED";

            appendHistory(
                changeType,
                beforeDomain.status().name(),
                afterDomain.status().name(),
                actor.actorType(),
                actor.userId(),
                afterDomain.holderId(),
                actor.operationalScope(),
                beforeJson,
                afterJson,
                effectiveCorrelationId
            );
            publishOutboxEvent(
                orgContext,
                afterDomain.id(),
                eventType,
                afterJson,
                effectiveCorrelationId
            );
            recordAcceptedAudit(effectiveCorrelationId, operationCode, afterDomain.id(), actor, afterDomain.holderId(),
                afterJson);
            return afterDomain;
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, operationCode, reservationId, actor, holderRef.get(), ex);
            throw ex;
        }
    }

    private static void assertActorScopeAndRole(ActorContext actor) {
        if (actor == null) {
            throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        OperationalScope scope = actor.operationalScope();
        if (scope == OperationalScope.AMB_03_MANAGEMENT) {
            if (!"AD".equals(actor.actorRole()) && !"MG".equals(actor.actorRole())) {
                throw new ReservationsBusinessException(
                    ErrorCode.NO_PERMISSION,
                    "Management approval requires AD or MG role"
                );
            }
            return;
        }
        if (scope == OperationalScope.AMB_02_PROFESSIONAL) {
            if (!"PF".equals(actor.actorRole())) {
                throw new ReservationsBusinessException(
                    ErrorCode.NO_PERMISSION,
                    "Workspace approval requires PF role"
                );
            }
            return;
        }
        throw new ReservationsBusinessException(
            ErrorCode.SCOPE_VIOLATION,
            "Approval operations are restricted to AMB_03_MANAGEMENT or AMB_02_PROFESSIONAL"
        );
    }

    private void assertProfessionalDelegationAllowed(ActorContext actor, List<StoredReservationLine> lines) {
        boolean foundAnyApprovalLine = false;
        for (StoredReservationLine line : lines) {
            CatalogResource resource = resourceLookup.apply(line.resourceId());
            if (!resource.requiresApproval()) {
                continue;
            }
            foundAnyApprovalLine = true;
            boolean ownsResource = (resource.linkedUserId() != null && resource.linkedUserId().equals(actor.userId()))
                || (actor.linkedPersonResourceId() != null && actor.linkedPersonResourceId().equals(resource.id()));
            if (!resource.allowProfessionalApproval() || !ownsResource) {
                throw new ReservationsBusinessException(
                    ErrorCode.NO_PERMISSION,
                    "Professional actor is not permitted to decide on resource " + resource.id()
                );
            }
        }
        if (!foundAnyApprovalLine) {
            throw new ReservationsBusinessException(
                ErrorCode.NO_PERMISSION,
                "Reservation contains no delegated professional approval resource"
            );
        }
    }

    private void appendHistory(
        HistoryChangeType changeType,
        String previousStatus,
        String newStatus,
        ActorType actorType,
        UUID requesterId,
        UUID holderId,
        OperationalScope scope,
        String beforeJson,
        String afterJson,
        String correlationId
    ) {
        ReservationHistoryBusiness history = historyBusinessSupplier.get();
        if (history == null) {
            return;
        }
        history.appendHistoryInCurrentTx(new RecordHistoryCommand(
            extractReservationId(afterJson),
            changeType,
            previousStatus,
            newStatus,
            actorType,
            requesterId,
            holderId,
            scope,
            beforeJson,
            afterJson,
            correlationId
        ));
    }

    private void publishOutboxEvent(
        OrganizationContext orgContext,
        UUID reservationId,
        String eventType,
        String payloadJson,
        String correlationId
    ) {
        OutboxPublisherBusiness outbox = outboxBusinessSupplier.get();
        if (outbox == null || orgContext == null || orgContext.organizationId() == null) {
            return;
        }
        outbox.publishInCurrentTx(new PublishDomainEventCommand(
            orgContext.organizationId(),
            TARGET_ENTITY_RESERVATION,
            reservationId,
            eventType,
            1,
            payloadJson,
            correlationId
        ));
    }

    private void recordAcceptedAudit(
        String correlationId,
        String operationCode,
        UUID reservationId,
        ActorContext actor,
        UUID holderId,
        String detailsJson
    ) {
        AuditLogBusiness audit = auditBusinessSupplier.get();
        if (audit == null || actor == null) {
            return;
        }
        audit.recordAuditInAutonomousTx(new RecordAuditCommand(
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

    private void recordRejectedAudit(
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
        AuditLogBusiness audit = auditBusinessSupplier.get();
        if (audit == null) {
            return;
        }
        audit.recordAuditInAutonomousTx(new RecordAuditCommand(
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
            ex.getErrorCode().name(),
            "{\"errorCode\":\"" + ex.getErrorCode().name() + "\"}"
        ));
    }

    private static Reservation mapToDomain(StoredReservationAggregate aggregate) {
        StoredReservation r = aggregate.reservation();
        List<ReservationLineItem> items = aggregate.lines().stream()
            .map(l -> new ReservationLineItem(
                l.id(), l.reservationId(), l.lineNumber(), l.resourceId(), l.resourceRootId(),
                l.startAt(), l.endAt(), l.requestedUnits(), l.exclusive(), l.status(),
                l.lineAmountMinor(), l.currencyCode()
            ))
            .toList();
        return new Reservation(
            r.id(),
            r.requesterId(),
            r.holderId(),
            OperationalScope.valueOf(r.originScope()),
            ReservationStatus.valueOf(r.status()),
            r.pendingReason(),
            r.expiresAt(),
            r.totalAmountMinor(),
            r.currencyCode(),
            r.paymentStatus(),
            r.attendanceStatus(),
            r.version(),
            r.createdAt(),
            r.updatedAt(),
            items
        );
    }

    private static UUID extractReservationId(String snapshotJson) {
        int start = snapshotJson.indexOf("\"id\":\"") + 6;
        int end = snapshotJson.indexOf('"', start);
        return UUID.fromString(snapshotJson.substring(start, end));
    }

    private static String buildNonPiiSnapshotJson(Reservation reservation) {
        return "{\"id\":\"" + reservation.id()
            + "\",\"status\":\"" + reservation.status().name()
            + "\",\"version\":" + reservation.version()
            + ",\"holderId\":\"" + reservation.holderId() + "\"}";
    }

    private static String resolveCorrelationId(String correlationId) {
        return (correlationId == null || correlationId.isBlank()) ? UuidV7Utils.generate().toString() : correlationId;
    }
}
