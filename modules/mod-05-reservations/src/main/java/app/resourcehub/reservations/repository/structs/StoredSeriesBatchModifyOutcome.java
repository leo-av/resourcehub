package app.resourcehub.reservations.repository.structs;

import java.util.List;

public record StoredSeriesBatchModifyOutcome(
    List<StoredReservationAggregate> beforeAggregates,
    List<StoredReservationAggregate> afterAggregates,
    List<StoredReservation> expiredReservations
) {

    public StoredSeriesBatchModifyOutcome {
        beforeAggregates = beforeAggregates == null ? List.of() : List.copyOf(beforeAggregates);
        afterAggregates = afterAggregates == null ? List.of() : List.copyOf(afterAggregates);
        expiredReservations = expiredReservations == null ? List.of() : List.copyOf(expiredReservations);
    }
}
