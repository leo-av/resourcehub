package app.resourcehub.reservations.repository.structs;

import java.util.List;

public record StoredInsertWithInlineExpirationOutcome(
    StoredReservationAggregate aggregate,
    List<StoredReservation> expiredReservations
) {

    public StoredInsertWithInlineExpirationOutcome {
        expiredReservations = expiredReservations == null ? List.of() : List.copyOf(expiredReservations);
    }
}
