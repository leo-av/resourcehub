package app.resourcehub.reservations.repository.structs;

import java.util.List;

public record StoredModifyWithInlineExpirationOutcome(
    StoredReservationAggregate aggregate,
    List<StoredReservation> expiredReservations
) {

    public StoredModifyWithInlineExpirationOutcome {
        expiredReservations = expiredReservations == null ? List.of() : List.copyOf(expiredReservations);
    }
}
