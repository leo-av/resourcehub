package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.RecurringSeries;
import app.resourcehub.reservations.business.structs.RecurringSeriesResult;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.SeriesConflictPolicy;
import app.resourcehub.reservations.business.structs.SeriesFrequency;
import app.resourcehub.reservations.business.structs.SeriesLimits;
import app.resourcehub.reservations.business.structs.SeriesModificationScope;
import app.resourcehub.reservations.business.structs.SeriesSkippedOccurrence;
import app.resourcehub.reservations.business.utils.ReservationCapacityUtils;
import app.resourcehub.reservations.repository.logic.local.RecurringSeriesRepository;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredReservationSeries;
import app.resourcehub.reservations.repository.structs.StoredSeriesBatchModifyOutcome;
import app.resourcehub.reservations.repository.structs.StoredSeriesInsertOutcome;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import app.resourcehub.shared.business.structs.TimeInterval;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

public class RecurringSeriesBusiness {

    private static final String DEFAULT_CURRENCY = "EUR";
    private static final String LINE_STATUS_ACTIVE = "ACTIVE";
    private static final String PAYMENT_SIN_CARGO = "SIN_CARGO";
    private static final String TARGET_ENTITY_SERIES = "RESERVATION_SERIES";
    private static final String OP_SERIES_CREATE = "SERIES_CREATE";
    private static final String OP_SERIES_MODIFY = "SERIES_MODIFY";
    private static final String OP_SERIES_CANCEL = "SERIES_CANCEL";

    private final RecurringSeriesRepository seriesRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationBusiness reservationBusiness;
    private final Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private volatile Supplier<SeriesLimits> seriesLimitsLookup = () -> SeriesLimits.DEFAULT;

    public RecurringSeriesBusiness(
        RecurringSeriesRepository seriesRepository,
        ReservationRepository reservationRepository,
        ReservationBusiness reservationBusiness,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock
    ) {
        if (seriesRepository == null) {
            throw new IllegalArgumentException("seriesRepository must not be null");
        }
        if (reservationRepository == null) {
            throw new IllegalArgumentException("reservationRepository must not be null");
        }
        if (reservationBusiness == null) {
            throw new IllegalArgumentException("reservationBusiness must not be null");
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
        this.seriesRepository = seriesRepository;
        this.reservationRepository = reservationRepository;
        this.reservationBusiness = reservationBusiness;
        this.rulesBusinessSupplier = rulesBusinessSupplier;
        this.resourceLookup = resourceLookup;
        this.clock = clock;
    }

    public void registerSeriesLimitsLookup(Supplier<SeriesLimits> lookup) {
        this.seriesLimitsLookup = lookup != null ? lookup : () -> SeriesLimits.DEFAULT;
    }

    public RecurringSeriesResult createRecurringSeries(
        ActorContext actor,
        CreateRecurringSeriesCommand command,
        OrganizationContext orgContext
    ) {
        return createRecurringSeries(actor, command, orgContext, null);
    }

    public RecurringSeriesResult createRecurringSeries(
        ActorContext actor,
        CreateRecurringSeriesCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = ReservationBusiness.resolveCorrelationId(correlationId);
        UUID auditHolderId = actor != null ? actor.userId() : null;
        try {
            if (actor == null) {
                throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
            }
            if (command == null || orgContext == null || command.resourceId() == null
                || command.frequency() == null || command.conflictPolicy() == null
                || command.localStartTime() == null || command.seriesStartDate() == null
                || command.durationMinutes() <= 0) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "Recurring series parameters must be valid and complete"
                );
            }
            OperationalScope scope = actor.operationalScope();
            UUID holderId;
            if (scope == OperationalScope.AMB_01_CLIENT) {
                ReservationBusiness.assertDomainScopeAndHolder(
                    actor, OperationalScope.AMB_01_CLIENT, command.requestedHolderId()
                );
                holderId = actor.userId();
            } else if (scope == OperationalScope.AMB_03_MANAGEMENT) {
                ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
                holderId = command.requestedHolderId() != null ? command.requestedHolderId() : actor.userId();
                auditHolderId = holderId;
                if (!reservationBusiness.isHolderActive(holderId)) {
                    throw new ReservationsBusinessException(
                        ErrorCode.VALIDATION_FAILED,
                        "Target holder user does not exist or is not ACTIVE"
                    );
                }
            } else {
                ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
                holderId = actor.userId();
            }

            int units = command.requestedUnits() == null ? 1 : command.requestedUnits();
            if (units < 1) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "requestedUnits must be at least 1"
                );
            }

            SeriesLimits limits = resolveLimits();
            Set<DayOfWeek> weeklyDays = resolveWeeklyDays(command);
            List<LocalDate> candidateDates = expandCandidateDates(command, weeklyDays, limits);

            ZoneId zone = orgContext.zoneId();
            ResourceHierarchyFamily family = reservationBusiness.resolveHierarchyFamily(command.resourceId());
            CatalogResource resource = family.target();
            if (resource == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Resource not found: " + command.resourceId()
                );
            }
            reservationBusiness.assertResourceNatureAllowed(actor, resource.id());

            UUID seriesId = UuidV7Utils.generate();
            Instant now = clock.instant();
            boolean requiresApproval = resource.requiresApproval();
            String initialStatus = requiresApproval
                ? ReservationStatus.PENDING.name()
                : ReservationStatus.CONFIRMED.name();
            String pendingReason = requiresApproval ? "APPROVAL" : null;
            Instant expiresAt = requiresApproval ? reservationBusiness.computeApprovalExpiresAt(now) : null;

            List<StoredReservationAggregate> validAggregates = new ArrayList<>(candidateDates.size());
            List<StoredReservationLine> acceptedLinesSoFar = new ArrayList<>(candidateDates.size());
            List<SeriesSkippedOccurrence> skipped = new ArrayList<>();

            for (int i = 0; i < candidateDates.size(); i++) {
                int occurrenceIndex = i + 1;
                LocalDate localDate = candidateDates.get(i);
                LocalDateTime localDateTime = LocalDateTime.of(localDate, command.localStartTime());

                ZoneOffsetTransition transition = zone.getRules().getTransition(localDateTime);
                if (transition != null && transition.isGap()) {
                    String gapReason = "DST_NON_EXISTENT_LOCAL_TIME: " + localDateTime
                        + " does not exist in zone " + zone;
                    if (command.conflictPolicy() == SeriesConflictPolicy.ALL_OR_NOTHING) {
                        throw new ReservationsBusinessException(ErrorCode.AVAILABILITY_INVALID_INTERVAL, gapReason);
                    }
                    skipped.add(new SeriesSkippedOccurrence(
                        occurrenceIndex, localDate, ErrorCode.AVAILABILITY_INVALID_INTERVAL, gapReason
                    ));
                    continue;
                }

                // ADR-013: fall back overlap deterministically selects the first occurrence
                ZonedDateTime startZdt = ZonedDateTime.of(localDateTime, zone).withEarlierOffsetAtOverlap();
                Instant startAt = startZdt.toInstant();
                Instant endAt = startAt.plusSeconds(command.durationMinutes() * 60L);
                TimeInterval slot = new TimeInterval(startAt, endAt);

                try {
                    validateSingleSlot(family, resource, slot, units, acceptedLinesSoFar, Set.of(), now, orgContext);
                    UUID reservationId = UuidV7Utils.generate();
                    StoredReservation header = new StoredReservation(
                        reservationId,
                        actor.userId(),
                        holderId,
                        scope.name(),
                        initialStatus,
                        pendingReason,
                        expiresAt,
                        seriesId,
                        occurrenceIndex,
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
                    StoredReservationLine line = new StoredReservationLine(
                        UuidV7Utils.generate(),
                        reservationId,
                        (short) 1,
                        resource.id(),
                        resource.rootId(),
                        startAt,
                        endAt,
                        units,
                        resource.capacity() == 1,
                        LINE_STATUS_ACTIVE,
                        0L,
                        DEFAULT_CURRENCY
                    );
                    validAggregates.add(new StoredReservationAggregate(header, List.of(line)));
                    acceptedLinesSoFar.add(line);
                } catch (SharedDomainException domainEx) {
                    if (command.conflictPolicy() == SeriesConflictPolicy.ALL_OR_NOTHING) {
                        throw new ReservationsBusinessException(domainEx.getErrorCode(), domainEx.getMessage());
                    }
                    skipped.add(new SeriesSkippedOccurrence(
                        occurrenceIndex, localDate, domainEx.getErrorCode(), domainEx.getMessage()
                    ));
                }
            }

            if (validAggregates.isEmpty()) {
                ErrorCode primaryCode = skipped.isEmpty()
                    ? ErrorCode.BOOKING_CONFLICT
                    : skipped.getFirst().reasonCode();
                throw new ReservationsBusinessException(
                    primaryCode,
                    "No valid occurrences could be created for recurring series"
                );
            }

            StoredReservationSeries storedSeries = new StoredReservationSeries(
                seriesId,
                actor.userId(),
                holderId,
                command.frequency().name(),
                formatDaysOfWeekMask(command.frequency(), weeklyDays),
                command.conflictPolicy().name(),
                command.localStartTime(),
                command.durationMinutes(),
                command.seriesStartDate(),
                candidateDates.getLast(),
                candidateDates.size(),
                validAggregates.size(),
                skipped.size(),
                now
            );

            Map<UUID, Integer> capacityMap = Map.of(resource.id(), resource.capacity());
            Map<UUID, List<UUID>> hierarchyMap = family.relatedIds().isEmpty()
                ? Map.of()
                : Map.of(resource.id(), family.relatedIds());

            StoredSeriesInsertOutcome outcome;
            try {
                outcome = seriesRepository.insertSeriesWithCanonicalLocksAndExpiration(
                    List.of(resource.rootId()),
                    storedSeries,
                    validAggregates,
                    capacityMap,
                    hierarchyMap,
                    now,
                    () -> {
                        for (StoredReservationAggregate agg : validAggregates) {
                            StoredReservationLine line = agg.lines().getFirst();
                            reservationBusiness.validateSlotBookable(
                                family,
                                new TimeInterval(line.startAt(), line.endAt()),
                                orgContext
                            );
                        }
                    }
                );
            } catch (ReservationsRepositoryException ex) {
                throw mapRepositoryConflict(ex);
            }

            reservationBusiness.recordInlineExpirations(
                outcome.expiredReservations(), orgContext, effectiveCorrelationId
            );

            List<Reservation> createdDomain = new ArrayList<>(outcome.createdAggregates().size());
            for (StoredReservationAggregate agg : outcome.createdAggregates()) {
                Reservation res = ReservationBusiness.mapToDomain(agg);
                createdDomain.add(res);
                String afterJson = ReservationBusiness.buildNonPiiSnapshotJson(res);
                reservationBusiness.appendHistory(
                    HistoryChangeType.CREATED,
                    null,
                    res.status().name(),
                    actor,
                    res.holderId(),
                    null,
                    afterJson,
                    effectiveCorrelationId
                );
                if (res.status() == ReservationStatus.PENDING) {
                    reservationBusiness.publishOutboxEvent(
                        orgContext, res.id(), "RESERVATION_PENDING_APPROVAL", afterJson, effectiveCorrelationId
                    );
                }
            }

            String seriesPayload = "{\"seriesId\":\"" + storedSeries.id()
                + "\",\"createdOccurrences\":" + outcome.series().createdOccurrences()
                + ",\"skippedOccurrences\":" + outcome.series().skippedOccurrences() + "}";
            reservationBusiness.publishOutboxAggregateEvent(
                orgContext, TARGET_ENTITY_SERIES, storedSeries.id(),
                "RESERVATION_SERIES_CREATED", seriesPayload, effectiveCorrelationId
            );
            reservationBusiness.recordAcceptedAudit(
                effectiveCorrelationId, OP_SERIES_CREATE, storedSeries.id(), actor, holderId, seriesPayload
            );

            return new RecurringSeriesResult(
                mapSeriesToDomain(outcome.series()),
                null,
                createdDomain,
                skipped,
                List.of()
            );
        } catch (ReservationsBusinessException ex) {
            reservationBusiness.recordRejectedAudit(
                effectiveCorrelationId, OP_SERIES_CREATE, null, actor, auditHolderId, ex
            );
            throw ex;
        }
    }

    public RecurringSeriesResult cancelRecurringSeries(
        ActorContext actor,
        UUID seriesId,
        SeriesModificationScope scope,
        UUID targetReservationId,
        OrganizationContext orgContext,
        String correlationId
    ) {
        return modifyRecurringSeries(
            actor,
            seriesId,
            ModifyRecurringSeriesCommand.cancelScope(scope, targetReservationId),
            orgContext,
            correlationId
        );
    }

    public RecurringSeriesResult modifyRecurringSeries(
        ActorContext actor,
        UUID seriesId,
        ModifyRecurringSeriesCommand command,
        OrganizationContext orgContext
    ) {
        return modifyRecurringSeries(actor, seriesId, command, orgContext, null);
    }

    public RecurringSeriesResult modifyRecurringSeries(
        ActorContext actor,
        UUID seriesId,
        ModifyRecurringSeriesCommand command,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = ReservationBusiness.resolveCorrelationId(correlationId);
        UUID auditHolderId = actor != null ? actor.userId() : null;
        String opCode = (command != null && command.cancel()) ? OP_SERIES_CANCEL : OP_SERIES_MODIFY;
        try {
            if (actor == null) {
                throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
            }
            if (seriesId == null || command == null || command.scope() == null || orgContext == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "seriesId, command, scope and orgContext must not be null"
                );
            }
            if ((command.scope() == SeriesModificationScope.THIS_OCCURRENCE
                || command.scope() == SeriesModificationScope.THIS_AND_FOLLOWING)
                && command.targetReservationId() == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "targetReservationId is required for scope " + command.scope()
                );
            }

            StoredReservationSeries series = seriesRepository.findSeriesById(seriesId)
                .orElseThrow(() -> new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Recurring series not found: " + seriesId
                ));
            auditHolderId = series.holderId();

            OperationalScope actorScope = actor.operationalScope();
            if (actorScope == OperationalScope.AMB_01_CLIENT) {
                if (!series.holderId().equals(actor.userId())) {
                    ReservationBusiness.assertDomainScopeAndHolder(
                        actor, OperationalScope.AMB_01_CLIENT, series.holderId()
                    );
                }
            } else if (actorScope == OperationalScope.AMB_03_MANAGEMENT) {
                ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
            } else {
                ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
            }

            List<StoredReservationAggregate> allMembers = seriesRepository.findSeriesAggregates(seriesId);
            if (allMembers.isEmpty()) {
                throw new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Recurring series has no occurrences: " + seriesId
                );
            }

            Integer targetOccurrenceIndex = null;
            if (command.targetReservationId() != null) {
                for (StoredReservationAggregate agg : allMembers) {
                    if (agg.reservation().id().equals(command.targetReservationId())) {
                        targetOccurrenceIndex = agg.reservation().seriesOccurrenceIndex();
                        break;
                    }
                }
                if (targetOccurrenceIndex == null
                    && command.scope() != SeriesModificationScope.ALL_FUTURE) {
                    throw new ReservationsBusinessException(
                        ErrorCode.NOT_FOUND, "Target reservation does not belong to series"
                    );
                }
            }

            Instant now = clock.instant();
            List<StoredReservationAggregate> targeted = new ArrayList<>();
            List<StoredReservationAggregate> untouched = new ArrayList<>();
            Set<UUID> canonicalRoots = new HashSet<>();

            for (StoredReservationAggregate member : allMembers) {
                StoredReservation hdr = member.reservation();
                Instant memberStart = member.lines().isEmpty() ? null : member.lines().getFirst().startAt();
                boolean activeState = "PENDING".equals(hdr.status()) || "CONFIRMED".equals(hdr.status());
                boolean futureOrNow = memberStart != null && !memberStart.isBefore(now);
                boolean inScope = isInScope(command.scope(), hdr, command.targetReservationId(), targetOccurrenceIndex);
                if (activeState && futureOrNow && inScope) {
                    targeted.add(member);
                    for (StoredReservationLine line : member.lines()) {
                        canonicalRoots.add(line.resourceRootId());
                    }
                } else {
                    untouched.add(member);
                }
            }

            if (targeted.isEmpty()) {
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "No future active occurrences matched scope " + command.scope()
                );
            }

            if (command.cancel()) {
                return executeCancelScope(
                    actor, series, targeted, untouched, List.copyOf(canonicalRoots),
                    command.scope(), orgContext, effectiveCorrelationId, now
                );
            }

            return executeModifyScope(
                actor, series, command, targeted, untouched, List.copyOf(canonicalRoots),
                orgContext, effectiveCorrelationId, now
            );
        } catch (ReservationsBusinessException ex) {
            reservationBusiness.recordRejectedAudit(
                effectiveCorrelationId, opCode, seriesId, actor, auditHolderId, ex
            );
            throw ex;
        }
    }

    private RecurringSeriesResult executeCancelScope(
        ActorContext actor,
        StoredReservationSeries series,
        List<StoredReservationAggregate> targeted,
        List<StoredReservationAggregate> untouched,
        List<UUID> canonicalRoots,
        SeriesModificationScope scope,
        OrganizationContext orgContext,
        String correlationId,
        Instant now
    ) {
        List<UUID> targetIds = targeted.stream().map(a -> a.reservation().id()).toList();
        StoredSeriesBatchModifyOutcome outcome = seriesRepository.cancelSeriesOccurrencesWithCanonicalLocks(
            canonicalRoots,
            targetIds,
            ReservationBusiness.resolveCancellationSource(actor),
            now
        );

        reservationBusiness.recordInlineExpirations(outcome.expiredReservations(), orgContext, correlationId);

        List<Reservation> cancelledDomain = new ArrayList<>(outcome.afterAggregates().size());
        for (int i = 0; i < outcome.afterAggregates().size(); i++) {
            Reservation before = ReservationBusiness.mapToDomain(outcome.beforeAggregates().get(i));
            Reservation after = ReservationBusiness.mapToDomain(outcome.afterAggregates().get(i));
            cancelledDomain.add(after);
            reservationBusiness.appendHistory(
                HistoryChangeType.CANCELLED,
                before.status().name(),
                after.status().name(),
                actor,
                after.holderId(),
                ReservationBusiness.buildNonPiiSnapshotJson(before),
                ReservationBusiness.buildNonPiiSnapshotJson(after),
                correlationId
            );
        }

        String payload = "{\"seriesId\":\"" + series.id()
            + "\",\"scope\":\"" + scope.name()
            + "\",\"cancelledOccurrences\":" + cancelledDomain.size() + "}";
        reservationBusiness.publishOutboxAggregateEvent(
            orgContext, TARGET_ENTITY_SERIES, series.id(),
            "RESERVATION_SERIES_CANCELLED", payload, correlationId
        );
        reservationBusiness.recordAcceptedAudit(
            correlationId, OP_SERIES_CANCEL, series.id(), actor, series.holderId(), payload
        );

        List<Reservation> untouchedDomain = untouched.stream().map(ReservationBusiness::mapToDomain).toList();
        return new RecurringSeriesResult(
            mapSeriesToDomain(series), scope, cancelledDomain, List.of(), untouchedDomain
        );
    }

    private RecurringSeriesResult executeModifyScope(
        ActorContext actor,
        StoredReservationSeries series,
        ModifyRecurringSeriesCommand command,
        List<StoredReservationAggregate> targeted,
        List<StoredReservationAggregate> untouched,
        List<UUID> canonicalRoots,
        OrganizationContext orgContext,
        String correlationId,
        Instant now
    ) {
        LocalTime effectiveLocalTime = command.newLocalStartTime() != null
            ? command.newLocalStartTime()
            : series.localStartTime();
        int effectiveDurationMinutes = command.newDurationMinutes() != null
            ? command.newDurationMinutes()
            : series.durationMinutes();
        if (effectiveDurationMinutes <= 0) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED, "durationMinutes must be positive"
            );
        }
        if (command.newRequestedUnits() != null && command.newRequestedUnits() < 1) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED, "requestedUnits must be at least 1"
            );
        }
        SeriesConflictPolicy policy = command.conflictPolicy() != null
            ? command.conflictPolicy()
            : SeriesConflictPolicy.ALL_OR_NOTHING;

        ZoneId zone = orgContext.zoneId();
        Set<UUID> targetedIds = new HashSet<>(targeted.size());
        for (StoredReservationAggregate agg : targeted) {
            targetedIds.add(agg.reservation().id());
        }

        List<StoredReservationAggregate> updatedBatch = new ArrayList<>(targeted.size());
        List<StoredReservationLine> acceptedLines = new ArrayList<>(targeted.size());
        List<SeriesSkippedOccurrence> skipped = new ArrayList<>();
        List<Reservation> finalUntouched = new ArrayList<>(
            untouched.stream().map(ReservationBusiness::mapToDomain).toList()
        );
        Map<UUID, Integer> capacityMap = new LinkedHashMap<>();
        Map<UUID, List<UUID>> hierarchyMap = new LinkedHashMap<>();
        Map<UUID, ResourceHierarchyFamily> familyByResource = new LinkedHashMap<>();

        for (StoredReservationAggregate member : targeted) {
            StoredReservation hdr = member.reservation();
            StoredReservationLine firstLine = member.lines().getFirst();
            UUID resourceId = firstLine.resourceId();
            ResourceHierarchyFamily family = familyByResource.computeIfAbsent(
                resourceId, reservationBusiness::resolveHierarchyFamily
            );
            CatalogResource resource = family.target();
            int units = command.newRequestedUnits() != null ? command.newRequestedUnits() : firstLine.requestedUnits();
            LocalDate occDate = firstLine.startAt().atZone(zone).toLocalDate();
            int occIndex = hdr.seriesOccurrenceIndex() != null ? hdr.seriesOccurrenceIndex() : 0;
            LocalDateTime ldt = LocalDateTime.of(occDate, effectiveLocalTime);

            ZoneOffsetTransition transition = zone.getRules().getTransition(ldt);
            if (transition != null && transition.isGap()) {
                String gapReason = "DST_NON_EXISTENT_LOCAL_TIME: " + ldt + " does not exist in zone " + zone;
                if (policy == SeriesConflictPolicy.ALL_OR_NOTHING) {
                    throw new ReservationsBusinessException(ErrorCode.AVAILABILITY_INVALID_INTERVAL, gapReason);
                }
                skipped.add(new SeriesSkippedOccurrence(
                    occIndex, occDate, ErrorCode.AVAILABILITY_INVALID_INTERVAL, gapReason
                ));
                finalUntouched.add(ReservationBusiness.mapToDomain(member));
                continue;
            }

            ZonedDateTime startZdt = ZonedDateTime.of(ldt, zone).withEarlierOffsetAtOverlap();
            Instant newStartAt = startZdt.toInstant();
            Instant newEndAt = newStartAt.plusSeconds(effectiveDurationMinutes * 60L);
            TimeInterval slot = new TimeInterval(newStartAt, newEndAt);

            try {
                reservationBusiness.assertResourceNatureAllowed(actor, resource.id());
                validateSingleSlot(family, resource, slot, units, acceptedLines, targetedIds, now, orgContext);

                capacityMap.put(resource.id(), resource.capacity());
                if (!family.relatedIds().isEmpty()) {
                    hierarchyMap.put(resource.id(), family.relatedIds());
                }
                StoredReservationLine updatedLine = new StoredReservationLine(
                    firstLine.id(),
                    hdr.id(),
                    firstLine.lineNumber(),
                    resource.id(),
                    resource.rootId(),
                    newStartAt,
                    newEndAt,
                    units,
                    resource.capacity() == 1,
                    LINE_STATUS_ACTIVE,
                    firstLine.lineAmountMinor(),
                    firstLine.currencyCode()
                );
                updatedBatch.add(new StoredReservationAggregate(hdr, List.of(updatedLine)));
                acceptedLines.add(updatedLine);
            } catch (SharedDomainException domainEx) {
                if (policy == SeriesConflictPolicy.ALL_OR_NOTHING) {
                    throw new ReservationsBusinessException(domainEx.getErrorCode(), domainEx.getMessage());
                }
                skipped.add(new SeriesSkippedOccurrence(
                    occIndex, occDate, domainEx.getErrorCode(), domainEx.getMessage()
                ));
                finalUntouched.add(ReservationBusiness.mapToDomain(member));
            }
        }

        if (updatedBatch.isEmpty()) {
            ErrorCode primary = skipped.isEmpty()
                ? ErrorCode.BOOKING_CONFLICT
                : skipped.getFirst().reasonCode();
            throw new ReservationsBusinessException(primary, "No series occurrences could be modified");
        }

        StoredSeriesBatchModifyOutcome outcome;
        try {
            outcome = seriesRepository.modifySeriesOccurrencesWithCanonicalLocks(
                canonicalRoots,
                updatedBatch,
                capacityMap,
                hierarchyMap,
                now,
                () -> {
                    for (StoredReservationAggregate agg : updatedBatch) {
                        StoredReservationLine line = agg.lines().getFirst();
                        ResourceHierarchyFamily fam = familyByResource.get(line.resourceId());
                        reservationBusiness.validateSlotBookable(
                            fam, new TimeInterval(line.startAt(), line.endAt()), orgContext
                        );
                    }
                }
            );
        } catch (ReservationsRepositoryException ex) {
            throw mapRepositoryConflict(ex);
        }

        reservationBusiness.recordInlineExpirations(outcome.expiredReservations(), orgContext, correlationId);

        List<Reservation> modifiedDomain = new ArrayList<>(outcome.afterAggregates().size());
        for (int i = 0; i < outcome.afterAggregates().size(); i++) {
            Reservation before = ReservationBusiness.mapToDomain(outcome.beforeAggregates().get(i));
            Reservation after = ReservationBusiness.mapToDomain(outcome.afterAggregates().get(i));
            modifiedDomain.add(after);
            reservationBusiness.appendHistory(
                HistoryChangeType.MODIFIED,
                before.status().name(),
                after.status().name(),
                actor,
                after.holderId(),
                ReservationBusiness.buildNonPiiSnapshotJson(before),
                ReservationBusiness.buildNonPiiSnapshotJson(after),
                correlationId
            );
        }

        String payload = "{\"seriesId\":\"" + series.id()
            + "\",\"scope\":\"" + command.scope().name()
            + "\",\"modifiedOccurrences\":" + modifiedDomain.size() + "}";
        reservationBusiness.publishOutboxAggregateEvent(
            orgContext, TARGET_ENTITY_SERIES, series.id(),
            "RESERVATION_SERIES_MODIFIED", payload, correlationId
        );
        reservationBusiness.recordAcceptedAudit(
            correlationId, OP_SERIES_MODIFY, series.id(), actor, series.holderId(), payload
        );

        return new RecurringSeriesResult(
            mapSeriesToDomain(series), command.scope(), modifiedDomain, skipped, finalUntouched
        );
    }

    private void validateSingleSlot(
        ResourceHierarchyFamily family,
        CatalogResource resource,
        TimeInterval slot,
        int units,
        List<StoredReservationLine> acceptedInBatch,
        Set<UUID> excludedReservationIds,
        Instant referenceNow,
        OrganizationContext orgContext
    ) {
        reservationBusiness.validateSlotBookable(family, slot, orgContext);
        if (units > resource.capacity()) {
            throw new ReservationsBusinessException(
                ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                "Requested units exceed resource capacity"
            );
        }
        List<UUID> relatedIds = family.relatedIds();
        if (!relatedIds.isEmpty()) {
            for (StoredReservationLine prior : acceptedInBatch) {
                if (relatedIds.contains(prior.resourceId())
                    && prior.startAt().isBefore(slot.endAt())
                    && slot.startAt().isBefore(prior.endAt())) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_CONFLICT,
                        "Occurrence overlaps ancestor or descendant occurrence in the same series"
                    );
                }
            }
            List<StoredReservationLine> hierarchyOverlaps = filterExcluded(
                reservationRepository.findActiveLinesOverlappingForResources(
                    relatedIds, slot.startAt(), slot.endAt(), null, referenceNow
                ),
                excludedReservationIds
            );
            if (!hierarchyOverlaps.isEmpty()) {
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CONFLICT,
                    "Requested interval conflicts with an ancestor or descendant active reservation"
                );
            }
        }

        List<StoredReservationLine> batchSelfOverlaps = new ArrayList<>();
        for (StoredReservationLine prior : acceptedInBatch) {
            if (prior.resourceId().equals(resource.id())
                && prior.startAt().isBefore(slot.endAt())
                && slot.startAt().isBefore(prior.endAt())) {
                batchSelfOverlaps.add(prior);
            }
        }
        if (resource.capacity() == 1 && !batchSelfOverlaps.isEmpty()) {
            throw new ReservationsBusinessException(
                ErrorCode.BOOKING_CONFLICT,
                "Occurrence overlaps another occurrence in the same series"
            );
        }

        List<StoredReservationLine> dbOverlaps = filterExcluded(
            reservationRepository.findActiveLinesOverlapping(
                resource.id(), slot.startAt(), slot.endAt(), referenceNow
            ),
            excludedReservationIds
        );
        if (resource.capacity() == 1) {
            if (!dbOverlaps.isEmpty()) {
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CONFLICT,
                    "Requested interval conflicts with an existing active reservation"
                );
            }
        } else {
            List<StoredReservationLine> combined = new ArrayList<>(dbOverlaps.size() + batchSelfOverlaps.size());
            combined.addAll(dbOverlaps);
            combined.addAll(batchSelfOverlaps);
            int peak = ReservationCapacityUtils.peakOccupiedUnits(combined, slot.startAt(), slot.endAt());
            if (peak + units > resource.capacity()) {
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                    "Requested units exceed remaining resource capacity"
                );
            }
        }
    }

    private static List<StoredReservationLine> filterExcluded(
        List<StoredReservationLine> lines,
        Set<UUID> excludedReservationIds
    ) {
        if (lines.isEmpty() || excludedReservationIds.isEmpty()) {
            return lines;
        }
        return lines.stream()
            .filter(l -> !excludedReservationIds.contains(l.reservationId()))
            .toList();
    }

    private static boolean isInScope(
        SeriesModificationScope scope,
        StoredReservation header,
        UUID targetReservationId,
        Integer targetOccurrenceIndex
    ) {
        if (scope == SeriesModificationScope.ALL_FUTURE) {
            return true;
        }
        if (scope == SeriesModificationScope.THIS_OCCURRENCE) {
            return header.id().equals(targetReservationId);
        }
        Integer occIndex = header.seriesOccurrenceIndex();
        return occIndex != null && targetOccurrenceIndex != null && occIndex >= targetOccurrenceIndex;
    }

    private SeriesLimits resolveLimits() {
        SeriesLimits limits = seriesLimitsLookup.get();
        return limits != null ? limits : SeriesLimits.DEFAULT;
    }

    private static Set<DayOfWeek> resolveWeeklyDays(CreateRecurringSeriesCommand command) {
        if (command.frequency() != SeriesFrequency.WEEKLY) {
            return Set.of();
        }
        if (command.daysOfWeek() == null || command.daysOfWeek().isEmpty()) {
            return EnumSet.of(command.seriesStartDate().getDayOfWeek());
        }
        return EnumSet.copyOf(command.daysOfWeek());
    }

    private static String formatDaysOfWeekMask(SeriesFrequency frequency, Set<DayOfWeek> days) {
        if (frequency != SeriesFrequency.WEEKLY || days.isEmpty()) {
            return null;
        }
        StringBuilder sb = new StringBuilder();
        for (DayOfWeek day : DayOfWeek.values()) {
            if (days.contains(day)) {
                if (!sb.isEmpty()) {
                    sb.append(',');
                }
                sb.append(day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toUpperCase(Locale.ROOT));
            }
        }
        return sb.toString();
    }

    private static List<LocalDate> expandCandidateDates(
        CreateRecurringSeriesCommand command,
        Set<DayOfWeek> weeklyDays,
        SeriesLimits limits
    ) {
        LocalDate start = command.seriesStartDate();
        LocalDate end = command.seriesEndDate();
        Integer targetCount = command.occurrenceCount();

        if (end == null && (targetCount == null || targetCount < 1)) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Either seriesEndDate or positive occurrenceCount must be specified"
            );
        }
        if (end != null && end.isBefore(start)) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "seriesEndDate must not be before seriesStartDate"
            );
        }
        if (targetCount != null && targetCount < 1) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "occurrenceCount must be at least 1"
            );
        }
        if (targetCount != null && targetCount > limits.maxOccurrences()) {
            throw new ReservationsBusinessException(
                ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                "Requested occurrences exceed organization limit of " + limits.maxOccurrences()
            );
        }
        LocalDate maxAllowedDate = start.plusDays(limits.maxHorizonDays());
        if (end != null && end.isAfter(maxAllowedDate)) {
            throw new ReservationsBusinessException(
                ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                "Series horizon exceeds organization limit of " + limits.maxHorizonDays() + " days"
            );
        }

        List<LocalDate> dates = new ArrayList<>();
        if (command.frequency() == SeriesFrequency.DAILY) {
            LocalDate cursor = start;
            while (true) {
                if (end != null && cursor.isAfter(end)) {
                    break;
                }
                if (targetCount != null && dates.size() >= targetCount) {
                    break;
                }
                if (cursor.isAfter(maxAllowedDate)) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                        "Series horizon exceeds organization limit of " + limits.maxHorizonDays() + " days"
                    );
                }
                dates.add(cursor);
                if (dates.size() > limits.maxOccurrences()) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                        "Series exceeds organization limit of " + limits.maxOccurrences() + " occurrences"
                    );
                }
                cursor = cursor.plusDays(1);
            }
        } else if (command.frequency() == SeriesFrequency.WEEKLY) {
            LocalDate cursor = start;
            while (true) {
                if (end != null && cursor.isAfter(end)) {
                    break;
                }
                if (targetCount != null && dates.size() >= targetCount) {
                    break;
                }
                if (cursor.isAfter(maxAllowedDate)) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                        "Series horizon exceeds organization limit of " + limits.maxHorizonDays() + " days"
                    );
                }
                if (weeklyDays.contains(cursor.getDayOfWeek())) {
                    dates.add(cursor);
                    if (dates.size() > limits.maxOccurrences()) {
                        throw new ReservationsBusinessException(
                            ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                            "Series exceeds organization limit of " + limits.maxOccurrences() + " occurrences"
                        );
                    }
                }
                cursor = cursor.plusDays(1);
            }
        } else {
            YearMonth startMonth = YearMonth.from(start);
            int anchorDay = start.getDayOfMonth();
            int step = 0;
            while (true) {
                YearMonth ym = startMonth.plusMonths(step++);
                LocalDate candidate = ym.atDay(Math.min(anchorDay, ym.lengthOfMonth()));
                if (end != null && candidate.isAfter(end)) {
                    break;
                }
                if (targetCount != null && dates.size() >= targetCount) {
                    break;
                }
                if (candidate.isAfter(maxAllowedDate)) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                        "Series horizon exceeds organization limit of " + limits.maxHorizonDays() + " days"
                    );
                }
                dates.add(candidate);
                if (dates.size() > limits.maxOccurrences()) {
                    throw new ReservationsBusinessException(
                        ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                        "Series exceeds organization limit of " + limits.maxOccurrences() + " occurrences"
                    );
                }
            }
        }

        if (dates.isEmpty()) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Recurrence pattern yielded zero candidate dates"
            );
        }
        LocalDate effectiveLast = dates.getLast();
        if (ChronoUnit.DAYS.between(start, effectiveLast) > limits.maxHorizonDays()) {
            throw new ReservationsBusinessException(
                ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED,
                "Series horizon exceeds organization limit of " + limits.maxHorizonDays() + " days"
            );
        }
        return dates;
    }

    private static ReservationsBusinessException mapRepositoryConflict(ReservationsRepositoryException ex) {
        if (ex.isCapacityExceeded()) {
            return new ReservationsBusinessException(
                ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                "Requested units exceed remaining resource capacity"
            );
        }
        if ("23P01".equals(ex.getSqlState())) {
            return new ReservationsBusinessException(
                ErrorCode.BOOKING_CONFLICT,
                "Requested interval conflicts with an existing active reservation"
            );
        }
        return new ReservationsBusinessException(
            ErrorCode.TRANSITION_NOT_ALLOWED,
            ex.getMessage() != null ? ex.getMessage() : "Series persistence failed"
        );
    }

    private static RecurringSeries mapSeriesToDomain(StoredReservationSeries s) {
        return new RecurringSeries(
            s.id(),
            s.requesterId(),
            s.holderId(),
            SeriesFrequency.valueOf(s.frequencyCode()),
            s.daysOfWeekMask(),
            SeriesConflictPolicy.valueOf(s.conflictPolicy()),
            s.localStartTime(),
            s.durationMinutes(),
            s.seriesStartDate(),
            s.seriesEndDate(),
            s.requestedOccurrences(),
            s.createdOccurrences(),
            s.skippedOccurrences(),
            s.createdAt()
        );
    }
}
