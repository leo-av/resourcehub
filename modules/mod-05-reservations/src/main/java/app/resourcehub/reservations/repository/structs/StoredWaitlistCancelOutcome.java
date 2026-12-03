package app.resourcehub.reservations.repository.structs;

public record StoredWaitlistCancelOutcome(
    boolean found,
    boolean invalidTransition,
    StoredWaitlistEntry entry,
    StoredReservationAggregate beforeReleasedReservation,
    StoredReservationAggregate afterReleasedReservation
) {
}
