package app.resourcehub.reservations.business.structs;

import java.util.List;

public record RecurringSeriesResult(
    RecurringSeries series,
    SeriesModificationScope appliedScope,
    List<Reservation> reservations,
    List<SeriesSkippedOccurrence> skippedOccurrences,
    List<Reservation> untouchedReservations
) {

    public RecurringSeriesResult {
        reservations = reservations == null ? List.of() : List.copyOf(reservations);
        skippedOccurrences = skippedOccurrences == null ? List.of() : List.copyOf(skippedOccurrences);
        untouchedReservations = untouchedReservations == null ? List.of() : List.copyOf(untouchedReservations);
    }
}
