package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.access.business.logic.instance.AuthorizationBusiness;
import app.resourcehub.access.business.structs.AccessBusinessException;
import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.availability.business.structs.AvailabilityBusinessException;
import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.TemporalBlock;
import app.resourcehub.reservations.business.structs.BlockConflictPreview;
import app.resourcehub.reservations.business.structs.ConflictingReservationItem;
import app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification;
import app.resourcehub.reservations.business.structs.ForcedManualBlockResult;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.StoredCancelledTransition;
import app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine;
import app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

public class ManualBlockOrchestratorBusiness {

    private static final int MAX_REASON_LENGTH = 255;
    private static final String CANCELLATION_FORCED_MANUAL_BLOCK = "FORCED_MANUAL_BLOCK";
    private static final String TARGET_ENTITY_RESERVATION = "RESERVATION";
    private static final String TARGET_ENTITY_BLOCK = "TEMPORAL_BLOCK";
    private static final String OP_BLOCK_PREVIEW = "MANUAL_BLOCK_PREVIEW";
    private static final String OP_BLOCK_CREATE = "MANUAL_BLOCK_CREATE";
    private static final String OP_BLOCK_FORCED_CANCEL = "MANUAL_BLOCK_FORCED_CANCEL";
    private static final AuthorizationBusiness DEFAULT_AUTHZ = new AuthorizationBusiness();

    private final ReservationRepository reservationRepository;
    private final Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private final Supplier<ReservationHistoryBusiness> historyBusinessSupplier;
    private final Supplier<AuditLogBusiness> auditBusinessSupplier;
    private final Consumer<ForcedBlockCancellationNotification> notificationListener;
    private volatile Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup;

    public ManualBlockOrchestratorBusiness(
        ReservationRepository reservationRepository,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock,
        Supplier<ReservationHistoryBusiness> historyBusinessSupplier,
        Supplier<AuditLogBusiness> auditBusinessSupplier,
        Consumer<ForcedBlockCancellationNotification> notificationListener
    ) {
        if (reservationRepository == null || rulesBusinessSupplier == null
            || resourceLookup == null || clock == null) {
            throw new IllegalArgumentException(
                "reservationRepository, rulesBusinessSupplier, resourceLookup and clock must not be null"
            );
        }
        this.reservationRepository = reservationRepository;
        this.rulesBusinessSupplier = rulesBusinessSupplier;
        this.resourceLookup = resourceLookup;
        this.clock = clock;
        this.historyBusinessSupplier = historyBusinessSupplier != null ? historyBusinessSupplier : () -> null;
        this.auditBusinessSupplier = auditBusinessSupplier != null ? auditBusinessSupplier : () -> null;
        this.notificationListener = notificationListener != null ? notificationListener : n -> { };
    }

    public void registerHierarchyFamilyLookup(
        Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup
    ) {
        this.hierarchyFamilyLookup = hierarchyFamilyLookup;
    }

    public BlockConflictPreview previewBlockConflicts(
        ActorContext actor,
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        try {
            assertConsoleManagement(actor);
            if (resourceId == null) {
                throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "resourceId must not be null");
            }
            if (startAt == null || endAt == null || !startAt.isBefore(endAt)) {
                throw new ReservationsBusinessException(
                    ErrorCode.AVAILABILITY_INVALID_INTERVAL,
                    "Block preview requires startAt < endAt"
                );
            }
            CatalogResource target = resourceLookup.apply(resourceId);
            List<UUID> familyIds = resolveFamilyResourceIds(target.id());
            List<StoredConflictingReservationLine> rawConflicts =
                reservationRepository.findActiveConflictingLines(familyIds, startAt, endAt);
            List<ConflictingReservationItem> items = toUniqueConflictItems(rawConflicts);
            return new BlockConflictPreview(
                target.id(),
                startAt,
                endAt,
                items.size(),
                items,
                !items.isEmpty()
            );
        } catch (ReservationsBusinessException ex) {
            recordRejectedAudit(
                effectiveCorrelationId,
                OP_BLOCK_PREVIEW,
                TARGET_ENTITY_BLOCK,
                resourceId,
                actor,
                null,
                ex
            );
            throw ex;
        }
    }

    public ForcedManualBlockResult executeManualBlock(
        ActorContext actor,
        UUID resourceId,
        CreateTemporalBlockCommand command,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        try {
            assertConsoleManagement(actor);
            if (resourceId == null || command == null || command.origin() == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "resourceId, command and block origin must not be null"
                );
            }
            if (command.startAt() == null || command.endAt() == null
                || !command.startAt().isBefore(command.endAt())) {
                throw new ReservationsBusinessException(
                    ErrorCode.AVAILABILITY_INVALID_INTERVAL,
                    "Temporal block requires startAt < endAt"
                );
            }
            if (command.origin() == BlockOrigin.CALENDAR && command.confirmForce()) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "CALENDAR blocks cannot use forcedConfirmation"
                );
            }
            if (command.reason() != null && command.reason().trim().length() > MAX_REASON_LENGTH) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "reason exceeds max length of " + MAX_REASON_LENGTH
                );
            }

            CatalogResource target = resourceLookup.apply(resourceId);
            List<UUID> familyIds = resolveFamilyResourceIds(target.id());
            UUID rootId = target.rootId() != null ? target.rootId() : target.id();
            AvailabilityRulesBusiness rulesBusiness = rulesBusinessSupplier.get();

            StoredForcedBlockOutcome<TemporalBlock> outcome = reservationRepository
                .executeManualBlockWithCanonicalLocks(
                    rootId,
                    familyIds,
                    command.startAt(),
                    command.endAt(),
                    command.confirmForce(),
                    CANCELLATION_FORCED_MANUAL_BLOCK,
                    clock.instant(),
                    () -> {
                        try {
                            return rulesBusiness.registerBlock(
                                target.id(),
                                command.origin(),
                                command.startAt(),
                                command.endAt(),
                                command.confirmForce(),
                                command.externalCalendarEventId(),
                                command.reason(),
                                actor.userId()
                            );
                        } catch (AvailabilityBusinessException ex) {
                            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
                        }
                    },
                    TemporalBlock::id
                );

            if (outcome.conflictDetected()) {
                List<ConflictingReservationItem> conflictItems = toUniqueConflictItems(outcome.conflicts());
                ReservationsBusinessException conflictEx = new ReservationsBusinessException(
                    ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT,
                    "Manual block overlaps with " + conflictItems.size() + " active reservation(s)",
                    List.of(),
                    conflictItems
                );
                recordRejectedAudit(
                    effectiveCorrelationId,
                    OP_BLOCK_CREATE,
                    TARGET_ENTITY_BLOCK,
                    target.id(),
                    actor,
                    null,
                    conflictEx
                );
                throw conflictEx;
            }

            TemporalBlock block = outcome.block();
            List<StoredCancelledTransition> transitions = outcome.cancelledTransitions();
            List<UUID> cancelledReservationIds = new ArrayList<>(transitions.size());
            Map<UUID, UUID> holderToReservation = new LinkedHashMap<>();

            for (StoredCancelledTransition transition : transitions) {
                StoredReservation before = transition.before().reservation();
                StoredReservation after = transition.after().reservation();
                String beforeJson = buildNonPiiSnapshotJson(transition.before());
                String afterJson = buildNonPiiSnapshotJson(transition.after());
                appendHistory(
                    after.id(),
                    HistoryChangeType.CANCELLED,
                    before.status(),
                    after.status(),
                    actor,
                    after.holderId(),
                    beforeJson,
                    afterJson,
                    effectiveCorrelationId
                );
                recordAcceptedAudit(
                    effectiveCorrelationId,
                    OP_BLOCK_FORCED_CANCEL,
                    TARGET_ENTITY_RESERVATION,
                    after.id(),
                    actor,
                    after.holderId(),
                    afterJson
                );
                cancelledReservationIds.add(after.id());
                holderToReservation.putIfAbsent(after.holderId(), after.id());
            }

            if (transitions.isEmpty()) {
                String blockAuditJson = "{\"blockId\":\"" + block.id()
                    + "\",\"resourceId\":\"" + block.resourceId()
                    + "\",\"forcedConfirmation\":" + block.forcedConfirmation()
                    + ",\"cancelledReservationsCount\":0}";
                recordAcceptedAudit(
                    effectiveCorrelationId,
                    OP_BLOCK_CREATE,
                    TARGET_ENTITY_BLOCK,
                    block.id(),
                    actor,
                    actor.userId(),
                    blockAuditJson
                );
            }

            int emitted = 0;
            for (Map.Entry<UUID, UUID> entry : holderToReservation.entrySet()) {
                notificationListener.accept(new ForcedBlockCancellationNotification(
                    block.id(),
                    block.resourceId(),
                    entry.getValue(),
                    entry.getKey(),
                    block.startAt(),
                    block.endAt(),
                    block.reason()
                ));
                emitted++;
            }

            return new ForcedManualBlockResult(
                block,
                cancelledReservationIds.size(),
                cancelledReservationIds,
                List.copyOf(holderToReservation.keySet()),
                emitted
            );
        } catch (ReservationsBusinessException ex) {
            if (ex.getErrorCode() != ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT) {
                recordRejectedAudit(
                    effectiveCorrelationId,
                    OP_BLOCK_CREATE,
                    TARGET_ENTITY_BLOCK,
                    resourceId,
                    actor,
                    null,
                    ex
                );
            }
            throw ex;
        }
    }

    private List<UUID> resolveFamilyResourceIds(UUID resourceId) {
        Function<UUID, ResourceHierarchyFamily> lookup = hierarchyFamilyLookup;
        if (lookup == null) {
            return List.of(resourceId);
        }
        ResourceHierarchyFamily family = lookup.apply(resourceId);
        if (family == null) {
            return List.of(resourceId);
        }
        return family.allMemberIds();
    }

    private static List<ConflictingReservationItem> toUniqueConflictItems(
        List<StoredConflictingReservationLine> lines
    ) {
        Map<UUID, ConflictingReservationItem> byReservation = new LinkedHashMap<>();
        for (StoredConflictingReservationLine row : lines) {
            StoredReservation res = row.reservation();
            StoredReservationLine line = row.line();
            byReservation.putIfAbsent(
                res.id(),
                new ConflictingReservationItem(
                    res.id(),
                    res.holderId(),
                    ReservationStatus.valueOf(res.status()),
                    line.resourceId(),
                    line.startAt(),
                    line.endAt(),
                    line.requestedUnits()
                )
            );
        }
        return List.copyOf(byReservation.values());
    }

    private static void assertConsoleManagement(ActorContext actor) {
        AuthorizationBusiness authz = app.resourcehub.access.business.B.isInitialized()
            ? app.resourcehub.access.business.B.authorization()
            : DEFAULT_AUTHZ;
        try {
            authz.assertConsoleOperation(actor, false);
        } catch (AccessBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    private void appendHistory(
        UUID reservationId,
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
            reservationId,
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

    private void recordAcceptedAudit(
        String correlationId,
        String operationCode,
        String targetEntity,
        UUID targetEntityId,
        ActorContext actor,
        UUID holderId,
        String detailsJson
    ) {
        AuditLogBusiness auditBusiness = auditBusinessSupplier.get();
        if (auditBusiness == null || actor == null) {
            return;
        }
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            targetEntity,
            targetEntityId,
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
        String targetEntity,
        UUID targetEntityId,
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
        String rejectionCategory = resolveRejectionCategory(ex.getErrorCode());
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            targetEntity,
            targetEntityId,
            actor.actorType(),
            actor.userId(),
            holderId,
            actor.actorRole(),
            actor.operationalScope(),
            AuditOutcome.REJECTED,
            rejectionCategory,
            ex.getErrorCode().name(),
            detailsJson
        ));
    }

    private static String resolveRejectionCategory(ErrorCode code) {
        if (code == ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT) {
            return "ACTIVE_RESERVATIONS_CONFLICT";
        }
        String raw = code.name();
        return raw.length() <= 40 ? raw : raw.substring(0, 40);
    }

    private static String buildNonPiiSnapshotJson(StoredReservationAggregate aggregate) {
        StoredReservation r = aggregate.reservation();
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"reservationId\":\"").append(r.id()).append('"')
            .append(",\"status\":\"").append(escapeJson(r.status())).append('"')
            .append(",\"version\":").append(r.version())
            .append(",\"totalAmountMinor\":").append(r.totalAmountMinor())
            .append(",\"currencyCode\":\"").append(escapeJson(r.currencyCode())).append('"');
        if (r.cancellationSource() != null) {
            sb.append(",\"cancellationSource\":\"").append(escapeJson(r.cancellationSource())).append('"');
        }
        if (r.causedByBlockId() != null) {
            sb.append(",\"causedByBlockId\":\"").append(r.causedByBlockId()).append('"');
        }
        sb.append(",\"lines\":[");
        List<StoredReservationLine> lines = aggregate.lines();
        for (int i = 0; i < lines.size(); i++) {
            StoredReservationLine line = lines.get(i);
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

    private static String resolveCorrelationId(String correlationId) {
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
}
