package app.resourcehub.reservations.business;

import app.resourcehub.reservations.business.logic.instance.EffectiveAvailabilityBusiness;
import app.resourcehub.reservations.business.logic.instance.ManualBlockOrchestratorBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.repository.R;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.shared.business.structs.ResourceNature;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

public final class B {

    private static EffectiveAvailabilityBusiness availabilityBusiness;
    private static ReservationBusiness reservationBusiness;
    private static ManualBlockOrchestratorBusiness blockOrchestratorBusiness;

    private B() {
        throw new UnsupportedOperationException("Static XF business injector");
    }

    public static void init() {
        init(Clock.systemUTC());
    }

    public static void init(Clock clock) {
        init(clock, null, null, null);
    }

    public static void init(
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver
    ) {
        init(clock, resourceNatureLookup, holderActiveChecker, actorSummaryResolver, null);
    }

    public static void init(
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener
    ) {
        init(
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            null
        );
    }

    public static void init(
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener,
        Consumer<ForcedBlockCancellationNotification> forcedBlockNotificationListener
    ) {
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        Function<UUID, CatalogResource> catalogLookup =
            resourceId -> app.resourcehub.resources.business.B.resources().getResourceDescriptor(resourceId);

        availabilityBusiness = new EffectiveAvailabilityBusiness(
            R.reservations(),
            app.resourcehub.availability.business.B::rules,
            catalogLookup
        );
        java.util.function.Supplier<app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness>
            historySupplier = () -> app.resourcehub.traceability.business.B.isInitialized()
                ? app.resourcehub.traceability.business.B.history()
                : null;
        java.util.function.Supplier<app.resourcehub.traceability.business.logic.instance.AuditLogBusiness>
            auditSupplier = () -> app.resourcehub.traceability.business.B.isInitialized()
                ? app.resourcehub.traceability.business.B.audit()
                : null;
        reservationBusiness = new ReservationBusiness(
            R.reservations(),
            app.resourcehub.availability.business.B::schedules,
            app.resourcehub.availability.business.B::rules,
            catalogLookup,
            effectiveClock,
            historySupplier,
            auditSupplier,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener
        );
        blockOrchestratorBusiness = new ManualBlockOrchestratorBusiness(
            R.reservations(),
            app.resourcehub.availability.business.B::rules,
            catalogLookup,
            effectiveClock,
            historySupplier,
            auditSupplier,
            forcedBlockNotificationListener
        );
        if (app.resourcehub.resources.business.B.isInitialized()) {
            app.resourcehub.resources.business.B.resources()
                .registerFutureOccupancyCheckPort(R.reservations()::findMaxCommittedFutureUnits);
            java.util.function.Function<
                UUID,
                app.resourcehub.resources.business.structs.ResourceHierarchyFamily
            > hierarchyLookup = app.resourcehub.resources.business.B.resources()::getHierarchyFamily;
            availabilityBusiness.registerHierarchyFamilyLookup(hierarchyLookup);
            reservationBusiness.registerHierarchyFamilyLookup(hierarchyLookup);
            blockOrchestratorBusiness.registerHierarchyFamilyLookup(hierarchyLookup);
        }
    }

    public static EffectiveAvailabilityBusiness availability() {
        if (availabilityBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return availabilityBusiness;
    }

    public static ReservationBusiness reservations() {
        if (reservationBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return reservationBusiness;
    }

    public static ManualBlockOrchestratorBusiness blockOrchestrator() {
        if (blockOrchestratorBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return blockOrchestratorBusiness;
    }

    public static void terminate() {
        if (app.resourcehub.resources.business.B.isInitialized()) {
            app.resourcehub.resources.business.B.resources().registerFutureOccupancyCheckPort(null);
        }
        availabilityBusiness = null;
        reservationBusiness = null;
        blockOrchestratorBusiness = null;
    }
}
