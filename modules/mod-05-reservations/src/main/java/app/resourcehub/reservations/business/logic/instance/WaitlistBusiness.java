package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.reservations.business.structs.WaitlistPromotionResult;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.reservations.business.structs.WaitlistStatus;
import app.resourcehub.reservations.business.utils.ReservationCapacityUtils;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.logic.local.WaitlistRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredWaitlistAcceptOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistCancelOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistEntry;
import app.resourcehub.reservations.repository.structs.StoredWaitlistExpiredOffer;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import app.resourcehub.shared.business.structs.TimeInterval;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import app.resourcehub.traceability.business.structs.HistoryChangeType;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class WaitlistBusiness {

    private static final String DEFAULT_CURRENCY = "EUR";
    private static final String LINE_STATUS_ACTIVE = "ACTIVE";
    private static final String PAYMENT_SIN_CARGO = "SIN_CARGO";
    private static final String TARGET_ENTITY_WAITLIST = "WAITLIST_ENTRY";
    private static final String OP_WAITLIST_JOIN = "WAITLIST_JOIN";
    private static final String OP_WAITLIST_ACCEPT = "WAITLIST_OFFER_ACCEPT";
    private static final String OP_WAITLIST_CANCEL = "WAITLIST_CANCEL";
    private static final String OP_WAITLIST_PROMOTE = "WAITLIST_PROMOTE";
    private static final String PENDING_REASON_WAITLIST_OFFER = "WAITLIST_OFFER";
    private static final Pattern LINE_PATTERN = Pattern.compile(
        "\"resourceId\":\"([0-9a-fA-F-]+)\",\"startAt\":\"([^\"]+)\",\"endAt\":\"([^\"]+)\""
    );
    private static final Set<String> RELEASE_EVENT_TYPES = Set.of(
        "RESERVATION_CANCELLED",
        "RESERVATION_REJECTED",
        "RESERVATION_EXPIRED",
        "TEMPORAL_BLOCK_RELEASED"
    );

    private final WaitlistRepository waitlistRepository;
    private final ReservationRepository reservationRepository;
    private final ReservationBusiness reservationBusiness;
    private final EffectiveAvailabilityBusiness availabilityBusiness;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private volatile Supplier<WaitlistSettings> waitlistSettingsLookup = () -> WaitlistSettings.DEFAULT;
    private volatile BiFunction<UUID, UUID, Integer> priorityScoreResolver = (holderId, resourceId) -> 0;
    private volatile BiPredicate<UUID, UUID> candidateEligibilityChecker = (holderId, resourceId) -> true;

    public WaitlistBusiness(
        WaitlistRepository waitlistRepository,
        ReservationRepository reservationRepository,
        ReservationBusiness reservationBusiness,
        EffectiveAvailabilityBusiness availabilityBusiness,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock
    ) {
        if (waitlistRepository == null) {
            throw new IllegalArgumentException("waitlistRepository must not be null");
        }
        if (reservationRepository == null) {
            throw new IllegalArgumentException("reservationRepository must not be null");
        }
        if (reservationBusiness == null) {
            throw new IllegalArgumentException("reservationBusiness must not be null");
        }
        if (availabilityBusiness == null) {
            throw new IllegalArgumentException("availabilityBusiness must not be null");
        }
        if (resourceLookup == null) {
            throw new IllegalArgumentException("resourceLookup must not be null");
        }
        if (clock == null) {
            throw new IllegalArgumentException("clock must not be null");
        }
        this.waitlistRepository = waitlistRepository;
        this.reservationRepository = reservationRepository;
        this.reservationBusiness = reservationBusiness;
        this.availabilityBusiness = availabilityBusiness;
        this.resourceLookup = resourceLookup;
        this.clock = clock;
    }

    public void registerWaitlistSettingsLookup(Supplier<WaitlistSettings> lookup) {
        this.waitlistSettingsLookup = lookup != null ? lookup : () -> WaitlistSettings.DEFAULT;
    }

    public void registerPriorityScoreResolver(BiFunction<UUID, UUID, Integer> resolver) {
        this.priorityScoreResolver = resolver != null ? resolver : (h, r) -> 0;
    }

    public void registerCandidateEligibilityChecker(BiPredicate<UUID, UUID> checker) {
        this.candidateEligibilityChecker = checker != null ? checker : (h, r) -> true;
    }

    public WaitlistEntry joinWaitlist(
        ActorContext actor,
        JoinWaitlistCommand command,
        OrganizationContext orgContext
    ) {
        return joinWaitlist(actor, command, orgContext, null);
    }

    public WaitlistEntry joinWaitlist(
        ActorContext actor,
        JoinWaitlistCommand command,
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
                || command.startAt() == null || command.endAt() == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "resourceId, startAt, endAt and orgContext are mandatory"
                );
            }
            Instant now = clock.instant();
            if (!command.startAt().isBefore(command.endAt()) || !command.startAt().isAfter(now)) {
                throw new ReservationsBusinessException(
                    ErrorCode.AVAILABILITY_INVALID_INTERVAL,
                    "Waitlist requires a valid future interval"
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

            ResourceHierarchyFamily family = reservationBusiness.resolveHierarchyFamily(command.resourceId());
            CatalogResource resource = family.target();
            if (resource == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Resource not found: " + command.resourceId()
                );
            }
            reservationBusiness.assertResourceNatureAllowed(actor, resource.id());
            if (units > resource.capacity()) {
                throw new ReservationsBusinessException(
                    ErrorCode.BOOKING_CAPACITY_EXCEEDED,
                    "Requested units exceed resource capacity"
                );
            }

            TimeInterval slot = new TimeInterval(command.startAt(), command.endAt());
            reservationBusiness.validateSlotBookable(family, slot, orgContext);

            WaitlistSettings settings = resolveSettings();
            WaitlistPromotionMode mode = command.promotionMode() != null
                ? command.promotionMode()
                : WaitlistPromotionMode.OFFER;
            Integer scoreBoxed = priorityScoreResolver.apply(holderId, resource.id());
            int priorityScore = scoreBoxed != null ? scoreBoxed : 0;

            UUID entryId = UuidV7Utils.generate();
            StoredWaitlistEntry stored = new StoredWaitlistEntry(
                entryId,
                resource.id(),
                holderId,
                actor.userId(),
                command.startAt(),
                command.endAt(),
                units,
                priorityScore,
                mode.name(),
                WaitlistStatus.ACTIVA.name(),
                null,
                null,
                now,
                now
            );

            StoredWaitlistEntry created = waitlistRepository.insertWithCanonicalLock(
                resource.rootId(),
                stored,
                now,
                () -> {
                    if (hasFreeCapacityForSlot(family, resource, slot, units, now)) {
                        throw new ReservationsBusinessException(
                            ErrorCode.BOOKING_WAITLIST_SLOT_AVAILABLE,
                            "Resource has enough free capacity; book directly without waitlist"
                        );
                    }
                    int activeCount = waitlistRepository.countActiveOverlapping(
                        resource.id(), slot.startAt(), slot.endAt()
                    );
                    if (activeCount >= settings.maxEntries()) {
                        throw new ReservationsBusinessException(
                            ErrorCode.BOOKING_WAITLIST_FULL,
                            "Waitlist has reached maximum active entries limit: " + settings.maxEntries()
                        );
                    }
                }
            );

            String details = "{\"entryId\":\"" + created.id()
                + "\",\"resourceId\":\"" + created.resourceId()
                + "\",\"priorityScore\":" + created.priorityScore() + "}";
            reservationBusiness.recordAcceptedAudit(
                effectiveCorrelationId, OP_WAITLIST_JOIN, created.id(), actor, holderId, details
            );
            return mapToDomain(created);
        } catch (ReservationsBusinessException ex) {
            reservationBusiness.recordRejectedAudit(
                effectiveCorrelationId, OP_WAITLIST_JOIN, null, actor, auditHolderId, ex
            );
            throw ex;
        }
    }

    public Reservation acceptWaitlistOffer(
        ActorContext actor,
        UUID entryId,
        OrganizationContext orgContext
    ) {
        return acceptWaitlistOffer(actor, entryId, orgContext, null);
    }

    public Reservation acceptWaitlistOffer(
        ActorContext actor,
        UUID entryId,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = ReservationBusiness.resolveCorrelationId(correlationId);
        UUID auditHolderId = actor != null ? actor.userId() : null;
        try {
            if (actor == null) {
                throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
            }
            if (entryId == null || orgContext == null) {
                throw new ReservationsBusinessException(
                    ErrorCode.VALIDATION_FAILED, "entryId and orgContext must not be null"
                );
            }
            StoredWaitlistEntry existing = waitlistRepository.findById(entryId)
                .orElseThrow(() -> new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Waitlist entry not found: " + entryId
                ));
            auditHolderId = existing.holderId();
            assertEntryAccess(actor, existing.holderId());

            CatalogResource resource = resourceLookup.apply(existing.resourceId());
            UUID rootId = resource != null ? resource.rootId() : existing.resourceId();
            Instant now = clock.instant();

            StoredWaitlistAcceptOutcome outcome = waitlistRepository.acceptOfferWithCanonicalLock(
                rootId, entryId, now
            );
            if (!outcome.found()) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Waitlist entry not found");
            }
            if (outcome.expiredOnAccept()) {
                if (outcome.beforeReservation() != null && outcome.afterReservation() != null) {
                    Reservation before = ReservationBusiness.mapToDomain(outcome.beforeReservation());
                    Reservation after = ReservationBusiness.mapToDomain(outcome.afterReservation());
                    String afterJson = ReservationBusiness.buildNonPiiSnapshotJson(after);
                    reservationBusiness.appendHistory(
                        HistoryChangeType.EXPIRED,
                        before.status().name(),
                        after.status().name(),
                        systemActor(orgContext.organizationId()),
                        after.holderId(),
                        ReservationBusiness.buildNonPiiSnapshotJson(before),
                        afterJson,
                        effectiveCorrelationId
                    );
                    reservationBusiness.publishOutboxEvent(
                        orgContext, after.id(), "RESERVATION_EXPIRED", afterJson, effectiveCorrelationId
                    );
                }
                // Salto automático inmediato al siguiente candidato ACTIVA en cola (AC-017)
                expireStaleOffersAndPromoteNext(
                    existing.resourceId(), existing.startAt(), existing.endAt(),
                    orgContext, effectiveCorrelationId
                );
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Waitlist offer has expired"
                );
            }
            if (outcome.invalidTransition()) {
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Waitlist entry is not in OFRECIDA status"
                );
            }

            Reservation before = ReservationBusiness.mapToDomain(outcome.beforeReservation());
            Reservation after = ReservationBusiness.mapToDomain(outcome.afterReservation());
            String afterJson = ReservationBusiness.buildNonPiiSnapshotJson(after);
            reservationBusiness.appendHistory(
                HistoryChangeType.APPROVED,
                before.status().name(),
                after.status().name(),
                actor,
                after.holderId(),
                ReservationBusiness.buildNonPiiSnapshotJson(before),
                afterJson,
                effectiveCorrelationId
            );
            reservationBusiness.publishOutboxAggregateEvent(
                orgContext, TARGET_ENTITY_WAITLIST, entryId,
                "WAITLIST_OFFER_ACCEPTED", afterJson, effectiveCorrelationId
            );
            reservationBusiness.recordAcceptedAudit(
                effectiveCorrelationId, OP_WAITLIST_ACCEPT, entryId, actor, existing.holderId(), afterJson
            );
            return after;
        } catch (ReservationsBusinessException ex) {
            reservationBusiness.recordRejectedAudit(
                effectiveCorrelationId, OP_WAITLIST_ACCEPT, entryId, actor, auditHolderId, ex
            );
            throw ex;
        }
    }

    public WaitlistEntry cancelWaitlistEntry(
        ActorContext actor,
        UUID entryId,
        OrganizationContext orgContext
    ) {
        return cancelWaitlistEntry(actor, entryId, orgContext, null);
    }

    public WaitlistEntry cancelWaitlistEntry(
        ActorContext actor,
        UUID entryId,
        OrganizationContext orgContext,
        String correlationId
    ) {
        String effectiveCorrelationId = ReservationBusiness.resolveCorrelationId(correlationId);
        UUID auditHolderId = actor != null ? actor.userId() : null;
        try {
            if (actor == null) {
                throw new ReservationsBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
            }
            if (entryId == null) {
                throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "entryId must not be null");
            }
            StoredWaitlistEntry existing = waitlistRepository.findById(entryId)
                .orElseThrow(() -> new ReservationsBusinessException(
                    ErrorCode.NOT_FOUND, "Waitlist entry not found: " + entryId
                ));
            auditHolderId = existing.holderId();
            assertEntryAccess(actor, existing.holderId());

            CatalogResource resource = resourceLookup.apply(existing.resourceId());
            UUID rootId = resource != null ? resource.rootId() : existing.resourceId();
            Instant now = clock.instant();
            String cancellationSource = ReservationBusiness.resolveCancellationSource(actor);

            StoredWaitlistCancelOutcome outcome = waitlistRepository.cancelEntryWithCanonicalLock(
                rootId, entryId, cancellationSource, now
            );
            if (!outcome.found()) {
                throw new ReservationsBusinessException(ErrorCode.NOT_FOUND, "Waitlist entry not found");
            }
            if (outcome.invalidTransition()) {
                throw new ReservationsBusinessException(
                    ErrorCode.TRANSITION_NOT_ALLOWED,
                    "Waitlist entry cannot be withdrawn from status " + outcome.entry().status()
                );
            }

            if (outcome.beforeReleasedReservation() != null && outcome.afterReleasedReservation() != null) {
                Reservation before = ReservationBusiness.mapToDomain(outcome.beforeReleasedReservation());
                Reservation after = ReservationBusiness.mapToDomain(outcome.afterReleasedReservation());
                reservationBusiness.appendHistory(
                    HistoryChangeType.CANCELLED,
                    before.status().name(),
                    after.status().name(),
                    actor,
                    after.holderId(),
                    ReservationBusiness.buildNonPiiSnapshotJson(before),
                    ReservationBusiness.buildNonPiiSnapshotJson(after),
                    effectiveCorrelationId
                );
                if (orgContext != null) {
                    expireStaleOffersAndPromoteNext(
                        existing.resourceId(), existing.startAt(), existing.endAt(),
                        orgContext, effectiveCorrelationId
                    );
                }
            }

            String details = "{\"entryId\":\"" + entryId + "\",\"status\":\"RETIRADA\"}";
            reservationBusiness.recordAcceptedAudit(
                effectiveCorrelationId, OP_WAITLIST_CANCEL, entryId, actor, existing.holderId(), details
            );
            return mapToDomain(outcome.entry());
        } catch (ReservationsBusinessException ex) {
            reservationBusiness.recordRejectedAudit(
                effectiveCorrelationId, OP_WAITLIST_CANCEL, entryId, actor, auditHolderId, ex
            );
            throw ex;
        }
    }

    public List<WaitlistEntry> listOwnWaitlist(ActorContext actor) {
        ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
        return waitlistRepository.findByHolderId(actor.userId()).stream()
            .map(WaitlistBusiness::mapToDomain)
            .toList();
    }

    public List<WaitlistEntry> listResourceWaitlist(ActorContext actor, UUID resourceId) {
        ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
        if (resourceId == null) {
            throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "resourceId must not be null");
        }
        return waitlistRepository.findByResourceId(resourceId).stream()
            .map(WaitlistBusiness::mapToDomain)
            .toList();
    }

    public WaitlistPromotionResult onDomainEvent(DomainEventEnvelope envelope, OrganizationContext orgContext) {
        if (envelope == null || orgContext == null || !RELEASE_EVENT_TYPES.contains(envelope.eventType())) {
            return new WaitlistPromotionResult(0, 0, List.of(), List.of());
        }
        Map<UUID, TimeInterval> releasedSlotsByResource = extractReleasedSlots(envelope);
        if (releasedSlotsByResource.isEmpty()) {
            return new WaitlistPromotionResult(0, 0, List.of(), List.of());
        }

        int totalPromoted = 0;
        int totalExpired = 0;
        List<WaitlistEntry> allUpdated = new ArrayList<>();
        List<Reservation> allCreatedRes = new ArrayList<>();

        for (Map.Entry<UUID, TimeInterval> entry : releasedSlotsByResource.entrySet()) {
            WaitlistPromotionResult step = expireStaleOffersAndPromoteNext(
                entry.getKey(),
                entry.getValue().startAt(),
                entry.getValue().endAt(),
                orgContext,
                envelope.correlationId()
            );
            totalPromoted += step.promotedCount();
            totalExpired += step.expiredOfferCount();
            allUpdated.addAll(step.updatedEntries());
            allCreatedRes.addAll(step.createdReservations());
        }
        return new WaitlistPromotionResult(totalPromoted, totalExpired, allUpdated, allCreatedRes);
    }

    public WaitlistPromotionResult expireStaleOffersAndPromoteNext(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        OrganizationContext orgContext,
        String correlationId
    ) {
        if (resourceId == null || rangeStart == null || rangeEnd == null || orgContext == null) {
            return new WaitlistPromotionResult(0, 0, List.of(), List.of());
        }
        String effectiveCorrelationId = ReservationBusiness.resolveCorrelationId(correlationId);
        Instant now = clock.instant();

        List<StoredWaitlistExpiredOffer> expiredOffers = waitlistRepository.expireStaleOffers(resourceId, now);
        List<WaitlistEntry> updatedEntries = new ArrayList<>();
        ActorContext sysActor = systemActor(orgContext.organizationId());
        for (StoredWaitlistExpiredOffer expired : expiredOffers) {
            updatedEntries.add(mapToDomain(expired.expiredEntry()));
            if (expired.expiredReservation() != null) {
                reservationBusiness.recordInlineExpirations(
                    List.of(expired.expiredReservation()), orgContext, effectiveCorrelationId
                );
            }
            String expJson = "{\"entryId\":\"" + expired.expiredEntry().id()
                + "\",\"status\":\"CADUCADA\"}";
            reservationBusiness.publishOutboxAggregateEvent(
                orgContext, TARGET_ENTITY_WAITLIST, expired.expiredEntry().id(),
                "WAITLIST_OFFER_EXPIRED", expJson, effectiveCorrelationId
            );
        }

        if (!rangeEnd.isAfter(now)) {
            return new WaitlistPromotionResult(0, expiredOffers.size(), updatedEntries, List.of());
        }

        ResourceHierarchyFamily family = reservationBusiness.resolveHierarchyFamily(resourceId);
        CatalogResource resource = family.target();
        if (resource == null || isSelfOrAncestorDisabled(family)) {
            return new WaitlistPromotionResult(0, expiredOffers.size(), updatedEntries, List.of());
        }

        WaitlistSettings settings = resolveSettings();
        List<StoredWaitlistEntry> candidates = waitlistRepository.findOrderedActiveCandidatesOverlapping(
            resourceId, rangeStart, rangeEnd
        );
        List<Reservation> createdReservations = new ArrayList<>();
        int promotedCount = 0;

        for (StoredWaitlistEntry candidate : candidates) {
            if (!candidate.startAt().isAfter(now)) {
                continue;
            }
            if (!candidateEligibilityChecker.test(candidate.holderId(), resourceId)) {
                waitlistRepository.markEntryDiscarded(candidate.id(), now);
                continue;
            }
            TimeInterval slot = new TimeInterval(candidate.startAt(), candidate.endAt());
            try {
                reservationBusiness.validateSlotBookable(family, slot, orgContext);
            } catch (SharedDomainException ex) {
                continue;
            }
            if (!hasFreeCapacityForSlot(family, resource, slot, candidate.requestedUnits(), now)) {
                continue;
            }

            boolean isOfferMode = WaitlistPromotionMode.OFFER.name().equals(candidate.promotionMode());
            UUID newResId = UuidV7Utils.generate();
            Instant offerExpiresAt = isOfferMode
                ? now.plus(settings.offerWindowMinutes(), ChronoUnit.MINUTES)
                : null;
            String resStatus = isOfferMode
                ? ReservationStatus.PENDING.name()
                : ReservationStatus.CONFIRMED.name();
            String pendingReason = isOfferMode ? PENDING_REASON_WAITLIST_OFFER : null;
            String targetEntryStatus = isOfferMode
                ? WaitlistStatus.OFRECIDA.name()
                : WaitlistStatus.ACEPTADA.name();

            StoredReservation header = new StoredReservation(
                newResId,
                candidate.requesterId(),
                candidate.holderId(),
                OperationalScope.SYSTEM.name(),
                resStatus,
                pendingReason,
                offerExpiresAt,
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
            StoredReservationLine line = new StoredReservationLine(
                UuidV7Utils.generate(),
                newResId,
                (short) 1,
                resource.id(),
                resource.rootId(),
                candidate.startAt(),
                candidate.endAt(),
                candidate.requestedUnits(),
                resource.capacity() == 1,
                LINE_STATUS_ACTIVE,
                0L,
                DEFAULT_CURRENCY
            );

            try {
                StoredWaitlistEntry promoted = waitlistRepository.promoteCandidateToReservationWithCanonicalLock(
                    resource.rootId(),
                    candidate.id(),
                    targetEntryStatus,
                    offerExpiresAt,
                    header,
                    line,
                    family.relatedIds(),
                    resource.capacity(),
                    now
                );
                Reservation createdDomain = ReservationBusiness.mapToDomain(
                    new StoredReservationAggregate(header, List.of(line))
                );
                String afterJson = ReservationBusiness.buildNonPiiSnapshotJson(createdDomain);
                reservationBusiness.appendHistory(
                    HistoryChangeType.CREATED,
                    null,
                    createdDomain.status().name(),
                    sysActor,
                    createdDomain.holderId(),
                    null,
                    afterJson,
                    effectiveCorrelationId
                );
                String eventType = isOfferMode ? "WAITLIST_OFFER_CREATED" : "WAITLIST_PROMOTED_AUTOMATIC";
                reservationBusiness.publishOutboxAggregateEvent(
                    orgContext, TARGET_ENTITY_WAITLIST, promoted.id(),
                    eventType, afterJson, effectiveCorrelationId
                );
                reservationBusiness.recordAcceptedAudit(
                    effectiveCorrelationId, OP_WAITLIST_PROMOTE, promoted.id(),
                    sysActor, promoted.holderId(), afterJson
                );

                updatedEntries.add(mapToDomain(promoted));
                createdReservations.add(createdDomain);
                promotedCount++;
            } catch (ReservationsRepositoryException ignoredConflict) {
                // Another concurrent transaction or larger unit requirement conflicted; evaluate next candidate
            }
        }

        return new WaitlistPromotionResult(
            promotedCount,
            expiredOffers.size(),
            updatedEntries,
            createdReservations
        );
    }

    private boolean hasFreeCapacityForSlot(
        ResourceHierarchyFamily family,
        CatalogResource resource,
        TimeInterval slot,
        int requestedUnits,
        Instant now
    ) {
        List<UUID> relatedIds = family.relatedIds();
        if (!relatedIds.isEmpty()) {
            List<StoredReservationLine> hierOverlaps = reservationRepository
                .findActiveLinesOverlappingForResources(
                    relatedIds, slot.startAt(), slot.endAt(), null, now
                );
            if (!hierOverlaps.isEmpty()) {
                return false;
            }
        }
        List<StoredReservationLine> ownOverlaps = reservationRepository.findActiveLinesOverlapping(
            resource.id(), slot.startAt(), slot.endAt(), now
        );
        if (resource.capacity() <= 1) {
            return ownOverlaps.isEmpty() && requestedUnits <= resource.capacity();
        }
        int peak = ReservationCapacityUtils.peakOccupiedUnits(ownOverlaps, slot.startAt(), slot.endAt());
        return peak + requestedUnits <= resource.capacity();
    }

    private Map<UUID, TimeInterval> extractReleasedSlots(DomainEventEnvelope envelope) {
        Map<UUID, TimeInterval> map = new LinkedHashMap<>();
        if (envelope.payloadJson() != null) {
            Matcher matcher = LINE_PATTERN.matcher(envelope.payloadJson());
            while (matcher.find()) {
                UUID resId = UUID.fromString(matcher.group(1));
                Instant start = Instant.parse(matcher.group(2));
                Instant end = Instant.parse(matcher.group(3));
                mergeSlot(map, resId, start, end);
            }
        }
        if (map.isEmpty() && envelope.aggregateId() != null) {
            reservationRepository.findById(envelope.aggregateId()).ifPresent(agg -> {
                for (StoredReservationLine line : agg.lines()) {
                    mergeSlot(map, line.resourceId(), line.startAt(), line.endAt());
                }
            });
        }
        return map;
    }

    private static void mergeSlot(Map<UUID, TimeInterval> map, UUID resourceId, Instant start, Instant end) {
        TimeInterval current = map.get(resourceId);
        if (current == null) {
            map.put(resourceId, new TimeInterval(start, end));
        } else {
            Instant minStart = start.isBefore(current.startAt()) ? start : current.startAt();
            Instant maxEnd = end.isAfter(current.endAt()) ? end : current.endAt();
            map.put(resourceId, new TimeInterval(minStart, maxEnd));
        }
    }

    private static void assertEntryAccess(ActorContext actor, UUID holderId) {
        if (actor.operationalScope() == OperationalScope.AMB_01_CLIENT) {
            if (!holderId.equals(actor.userId())) {
                ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, holderId);
            }
        } else if (actor.operationalScope() == OperationalScope.AMB_03_MANAGEMENT) {
            ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_03_MANAGEMENT, null);
        } else {
            ReservationBusiness.assertDomainScopeAndHolder(actor, OperationalScope.AMB_01_CLIENT, null);
        }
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

    private WaitlistSettings resolveSettings() {
        WaitlistSettings settings = waitlistSettingsLookup.get();
        return settings != null ? settings : WaitlistSettings.DEFAULT;
    }

    private static ActorContext systemActor(UUID orgId) {
        return new ActorContext(null, orgId, ActorType.SYSTEM, "SYS", OperationalScope.SYSTEM, null, Set.of());
    }

    private static WaitlistEntry mapToDomain(StoredWaitlistEntry s) {
        return new WaitlistEntry(
            s.id(),
            s.resourceId(),
            s.holderId(),
            s.requesterId(),
            s.startAt(),
            s.endAt(),
            s.requestedUnits(),
            s.priorityScore(),
            WaitlistPromotionMode.valueOf(s.promotionMode()),
            WaitlistStatus.valueOf(s.status()),
            s.offeredReservationId(),
            s.offerExpiresAt(),
            s.createdAt(),
            s.updatedAt()
        );
    }
}
