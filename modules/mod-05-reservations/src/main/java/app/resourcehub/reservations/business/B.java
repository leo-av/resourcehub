package app.resourcehub.reservations.business;

import app.resourcehub.reservations.business.logic.instance.ApprovalBusiness;
import app.resourcehub.reservations.business.logic.instance.EffectiveAvailabilityBusiness;
import app.resourcehub.reservations.business.logic.instance.ManualBlockOrchestratorBusiness;
import app.resourcehub.reservations.business.logic.instance.RecurringSeriesBusiness;
import app.resourcehub.reservations.business.logic.instance.ReservationBusiness;
import app.resourcehub.reservations.business.logic.instance.WaitlistBusiness;
import app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.SeriesLimits;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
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
    private static ApprovalBusiness approvalBusiness;
    private static RecurringSeriesBusiness recurringSeriesBusiness;
    private static WaitlistBusiness waitlistBusiness;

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
        init(
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            forcedBlockNotificationListener,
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
        Consumer<ForcedBlockCancellationNotification> forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup
    ) {
        init(
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            forcedBlockNotificationListener,
            approvalExpirationWindowHoursLookup,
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
        Consumer<ForcedBlockCancellationNotification> forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup,
        java.util.function.Supplier<SeriesLimits> seriesLimitsLookup
    ) {
        init(
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            forcedBlockNotificationListener,
            approvalExpirationWindowHoursLookup,
            seriesLimitsLookup,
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
        Consumer<ForcedBlockCancellationNotification> forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup,
        java.util.function.Supplier<SeriesLimits> seriesLimitsLookup,
        java.util.function.Supplier<WaitlistSettings> waitlistSettingsLookup
    ) {
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        Function<UUID, CatalogResource> catalogLookup =
            resourceId -> app.resourcehub.resources.business.B.resources().getResourceDescriptor(resourceId);

        availabilityBusiness = new EffectiveAvailabilityBusiness(
            R.reservations(),
            app.resourcehub.availability.business.B::rules,
            catalogLookup,
            effectiveClock
        );
        java.util.function.Supplier<app.resourcehub.traceability.business.logic.instance.ReservationHistoryBusiness>
            historySupplier = () -> app.resourcehub.traceability.business.B.isInitialized()
                ? app.resourcehub.traceability.business.B.history()
                : null;
        java.util.function.Supplier<app.resourcehub.traceability.business.logic.instance.AuditLogBusiness>
            auditSupplier = () -> app.resourcehub.traceability.business.B.isInitialized()
                ? app.resourcehub.traceability.business.B.audit()
                : null;
        java.util.function.Supplier<app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness>
            outboxSupplier = () -> app.resourcehub.events.business.B.isInitialized()
                ? app.resourcehub.events.business.B.outbox()
                : null;
        reservationBusiness = new ReservationBusiness(
            R.reservations(),
            app.resourcehub.availability.business.B::schedules,
            app.resourcehub.availability.business.B::rules,
            catalogLookup,
            effectiveClock,
            historySupplier,
            auditSupplier,
            outboxSupplier,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener
        );
        if (approvalExpirationWindowHoursLookup != null) {
            reservationBusiness.registerApprovalExpirationWindowHoursLookup(approvalExpirationWindowHoursLookup);
        }
        recurringSeriesBusiness = new RecurringSeriesBusiness(
            R.series(),
            R.reservations(),
            reservationBusiness,
            app.resourcehub.availability.business.B::rules,
            catalogLookup,
            effectiveClock
        );
        if (seriesLimitsLookup != null) {
            recurringSeriesBusiness.registerSeriesLimitsLookup(seriesLimitsLookup);
        }
        waitlistBusiness = new WaitlistBusiness(
            R.waitlist(),
            R.reservations(),
            reservationBusiness,
            availabilityBusiness,
            catalogLookup,
            effectiveClock
        );
        if (waitlistSettingsLookup != null) {
            waitlistBusiness.registerWaitlistSettingsLookup(waitlistSettingsLookup);
        }
        approvalBusiness = new ApprovalBusiness(
            R.approvals(),
            R.reservations(),
            catalogLookup,
            effectiveClock,
            historySupplier,
            auditSupplier,
            outboxSupplier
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
        Function<UUID, String> holderRoleLookup = holderId -> {
            if (!app.resourcehub.access.business.B.isInitialized() || holderId == null) {
                return "US";
            }
            try {
                return app.resourcehub.access.business.B.users().findById(holderId)
                    .map(acc -> acc.role().name())
                    .orElse("US");
            } catch (RuntimeException ex) {
                return "US";
            }
        };
        reservationBusiness.registerHolderRoleLookup(holderRoleLookup);
        if (app.resourcehub.policies.business.B.isInitialized()) {
            app.resourcehub.policies.business.B.evaluation()
                .registerHolderBookingHistoryLookup(R.reservations()::findActiveReservationStartInstantsByHolder);
            reservationBusiness.registerPolicyEvaluationSupplier(
                app.resourcehub.policies.business.B::evaluation
            );
            waitlistBusiness.registerPriorityScoreResolver((holderId, resourceId) ->
                app.resourcehub.policies.business.B.evaluation().resolveWaitlistPriority(
                    holderId, holderRoleLookup.apply(holderId), resourceId, null
                )
            );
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

    public static ApprovalBusiness approvals() {
        if (approvalBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return approvalBusiness;
    }

    public static RecurringSeriesBusiness series() {
        if (recurringSeriesBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return recurringSeriesBusiness;
    }

    public static WaitlistBusiness waitlist() {
        if (waitlistBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return waitlistBusiness;
    }

    public static void terminate() {
        if (app.resourcehub.resources.business.B.isInitialized()) {
            app.resourcehub.resources.business.B.resources().registerFutureOccupancyCheckPort(null);
        }
        availabilityBusiness = null;
        reservationBusiness = null;
        blockOrchestratorBusiness = null;
        approvalBusiness = null;
        recurringSeriesBusiness = null;
        waitlistBusiness = null;
    }
}
