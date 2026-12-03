package app.resourcehub.reservations.business.logic.instance;

import app.resourcehub.availability.business.logic.instance.AvailabilityRulesBusiness;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.EffectiveAvailability.CapacityWindow;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.utils.ReservationCapacityUtils;
import app.resourcehub.reservations.repository.logic.local.ReservationRepository;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.TimeInterval;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

public class EffectiveAvailabilityBusiness {

    private final ReservationRepository reservationRepository;
    private final Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier;
    private final Function<UUID, CatalogResource> resourceLookup;
    private final Clock clock;
    private volatile Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup;

    public EffectiveAvailabilityBusiness(
        ReservationRepository reservationRepository,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup
    ) {
        this(reservationRepository, rulesBusinessSupplier, resourceLookup, Clock.systemUTC());
    }

    public EffectiveAvailabilityBusiness(
        ReservationRepository reservationRepository,
        Supplier<AvailabilityRulesBusiness> rulesBusinessSupplier,
        Function<UUID, CatalogResource> resourceLookup,
        Clock clock
    ) {
        if (reservationRepository == null) {
            throw new IllegalArgumentException("reservationRepository must not be null");
        }
        if (rulesBusinessSupplier == null) {
            throw new IllegalArgumentException("rulesBusinessSupplier must not be null");
        }
        if (resourceLookup == null) {
            throw new IllegalArgumentException("resourceLookup must not be null");
        }
        this.reservationRepository = reservationRepository;
        this.rulesBusinessSupplier = rulesBusinessSupplier;
        this.resourceLookup = resourceLookup;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public void registerHierarchyFamilyLookup(
        Function<UUID, ResourceHierarchyFamily> hierarchyFamilyLookup
    ) {
        this.hierarchyFamilyLookup = hierarchyFamilyLookup;
    }

    public EffectiveAvailability calculate(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        OrganizationContext orgContext
    ) {
        return calculate(resourceId, new TimeInterval(startAt, endAt), orgContext);
    }

    public EffectiveAvailability calculate(
        UUID resourceId,
        TimeInterval range,
        OrganizationContext orgContext
    ) {
        if (resourceId == null || range == null || orgContext == null) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "resourceId, range and orgContext must not be null"
            );
        }

        ResourceHierarchyFamily family = resolveHierarchyFamily(resourceId);
        CatalogResource resource = family.target();
        // Nivel 1 de D-5: recurso DISABLED o cualquier ancestro DISABLED tiene 0 disponibilidad efectiva
        if (isSelfOrAncestorDisabled(family)) {
            return new EffectiveAvailability(
                resource.id(),
                resource.status(),
                resource.capacity(),
                range.startAt(),
                range.endAt(),
                List.of()
            );
        }

        // Niveles 4 y 2 de D-5: ventanas semanales IANA menos bloqueos temporales activos (incluye familia jerarquica)
        List<TimeInterval> openWindows = rulesBusinessSupplier.get()
            .evaluateOpenWindows(resourceId, range, orgContext);
        if (openWindows.isEmpty()) {
            return new EffectiveAvailability(
                resource.id(),
                resource.status(),
                resource.capacity(),
                range.startAt(),
                range.endAt(),
                List.of()
            );
        }

        // Nivel 5 de D-5: lineas ACTIVE propias + saturacion por reservas en ancestros/descendientes (RN-CAT-004)
        List<StoredReservationLine> effectiveLines = collectEffectiveOccupyingLines(
            family,
            range.startAt(),
            range.endAt()
        );
        List<CapacityWindow> capacityWindows = ReservationCapacityUtils.buildCapacityWindows(
            openWindows,
            effectiveLines,
            resource.capacity()
        );
        List<TimeInterval> availableIntervals = ReservationCapacityUtils.toAvailableIntervals(capacityWindows);

        return new EffectiveAvailability(
            resource.id(),
            resource.status(),
            resource.capacity(),
            range.startAt(),
            range.endAt(),
            availableIntervals,
            capacityWindows
        );
    }

    public int calculateRemainingCapacity(
        UUID resourceId,
        TimeInterval slot,
        OrganizationContext orgContext
    ) {
        if (resourceId == null || slot == null || orgContext == null) {
            throw new ReservationsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "resourceId, slot and orgContext must not be null"
            );
        }
        ResourceHierarchyFamily family = resolveHierarchyFamily(resourceId);
        CatalogResource resource = family.target();
        if (isSelfOrAncestorDisabled(family)) {
            return 0;
        }
        List<TimeInterval> openWindows = rulesBusinessSupplier.get()
            .evaluateOpenWindows(resourceId, slot, orgContext);
        if (!ReservationCapacityUtils.coversInterval(openWindows, slot)) {
            return 0;
        }
        List<StoredReservationLine> effectiveLines = collectEffectiveOccupyingLines(
            family,
            slot.startAt(),
            slot.endAt()
        );
        int peakOccupied = ReservationCapacityUtils.peakOccupiedUnits(
            effectiveLines,
            slot.startAt(),
            slot.endAt()
        );
        return Math.max(resource.capacity() - peakOccupied, 0);
    }

    private List<StoredReservationLine> collectEffectiveOccupyingLines(
        ResourceHierarchyFamily family,
        Instant rangeStart,
        Instant rangeEnd
    ) {
        CatalogResource resource = family.target();
        Instant now = clock.instant();
        List<StoredReservationLine> ownLines = reservationRepository.findActiveLinesOverlapping(
            resource.id(),
            rangeStart,
            rangeEnd,
            now
        );
        List<UUID> relatedIds = family.relatedIds();
        if (relatedIds.isEmpty()) {
            return ownLines;
        }
        List<StoredReservationLine> relatedLines = reservationRepository.findActiveLinesOverlappingForResources(
            relatedIds,
            rangeStart,
            rangeEnd,
            null,
            now
        );
        if (relatedLines.isEmpty()) {
            return ownLines;
        }
        List<StoredReservationLine> combined = new ArrayList<>(ownLines.size() + relatedLines.size());
        combined.addAll(ownLines);
        for (StoredReservationLine rel : relatedLines) {
            combined.add(new StoredReservationLine(
                rel.id(),
                rel.reservationId(),
                rel.lineNumber(),
                rel.resourceId(),
                rel.resourceRootId(),
                rel.startAt(),
                rel.endAt(),
                resource.capacity(),
                true,
                rel.status(),
                rel.lineAmountMinor(),
                rel.currencyCode()
            ));
        }
        return combined;
    }

    private ResourceHierarchyFamily resolveHierarchyFamily(UUID resourceId) {
        Function<UUID, ResourceHierarchyFamily> lookup = hierarchyFamilyLookup;
        if (lookup != null) {
            ResourceHierarchyFamily family = lookup.apply(resourceId);
            if (family != null) {
                return family;
            }
        }
        return new ResourceHierarchyFamily(resourceLookup.apply(resourceId), List.of(), List.of());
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
}
