package app.resourcehub.reservations.repository.structs;

import java.util.List;

public record StoredSeriesInsertOutcome(
    StoredReservationSeries series,
    List<StoredReservationAggregate> createdAggregates,
    List<StoredReservation> expiredReservations
) {

    public StoredSeriesInsertOutcome {
        createdAggregates = createdAggregates == null ? List.of() : List.copyOf(createdAggregates);
        expiredReservations = expiredReservations == null ? List.of() : List.copyOf(expiredReservations);
    }
}
