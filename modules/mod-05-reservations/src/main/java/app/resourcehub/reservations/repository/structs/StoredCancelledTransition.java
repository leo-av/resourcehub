package app.resourcehub.reservations.repository.structs;

public record StoredCancelledTransition(
    StoredReservationAggregate before,
    StoredReservationAggregate after
) {
}
