package app.resourcehub.reservations.business.structs;

import java.time.LocalTime;
import java.util.UUID;

public record ModifyRecurringSeriesCommand(
    SeriesModificationScope scope,
    UUID targetReservationId,
    boolean cancel,
    LocalTime newLocalStartTime,
    Integer newDurationMinutes,
    Integer newRequestedUnits,
    SeriesConflictPolicy conflictPolicy
) {

    public static ModifyRecurringSeriesCommand cancelScope(
        SeriesModificationScope scope,
        UUID targetReservationId
    ) {
        return new ModifyRecurringSeriesCommand(
            scope,
            targetReservationId,
            true,
            null,
            null,
            null,
            SeriesConflictPolicy.ALL_OR_NOTHING
        );
    }
}
