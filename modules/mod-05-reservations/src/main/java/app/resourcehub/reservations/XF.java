package app.resourcehub.reservations;

import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.B;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.repository.R;
import app.resourcehub.shared.business.structs.ResourceNature;
import java.time.Clock;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;
import javax.sql.DataSource;

public final class XF {

    private XF() {
        throw new UnsupportedOperationException("Utility XF architecture entry point");
    }

    public static void init() {
        R.init();
        B.init();
        A.init();
    }

    public static void init(DataSource dataSource) {
        R.init(dataSource);
        B.init();
        A.init();
    }

    public static void init(DataSource dataSource, Clock clock) {
        R.init(dataSource);
        B.init(clock);
        A.init();
    }

    public static void init(
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver
    ) {
        init(dataSource, clock, resourceNatureLookup, holderActiveChecker, actorSummaryResolver, null);
    }

    public static void init(
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener
    ) {
        init(
            dataSource,
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            null
        );
    }

    public static void init(
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification
        > forcedBlockNotificationListener
    ) {
        init(
            dataSource,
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
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification
        > forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup
    ) {
        init(
            dataSource,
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
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification
        > forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup,
        java.util.function.Supplier<app.resourcehub.reservations.business.structs.SeriesLimits> seriesLimitsLookup
    ) {
        init(
            dataSource,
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
        DataSource dataSource,
        Clock clock,
        Function<UUID, ResourceNature> resourceNatureLookup,
        Predicate<UUID> holderActiveChecker,
        Function<Set<UUID>, Map<UUID, ReservationActorSummary>> actorSummaryResolver,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.SessionCancelledNotification
        > sessionCancelledListener,
        java.util.function.Consumer<
            app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification
        > forcedBlockNotificationListener,
        java.util.function.IntSupplier approvalExpirationWindowHoursLookup,
        java.util.function.Supplier<app.resourcehub.reservations.business.structs.SeriesLimits> seriesLimitsLookup,
        java.util.function.Supplier<
            app.resourcehub.reservations.business.structs.WaitlistSettings
        > waitlistSettingsLookup
    ) {
        R.init(dataSource);
        B.init(
            clock,
            resourceNatureLookup,
            holderActiveChecker,
            actorSummaryResolver,
            sessionCancelledListener,
            forcedBlockNotificationListener,
            approvalExpirationWindowHoursLookup,
            seriesLimitsLookup,
            waitlistSettingsLookup
        );
        A.init();
    }

    public static void terminate() {
        A.terminate();
        B.terminate();
        R.terminate();
    }
}
