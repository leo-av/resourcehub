package app.resourcehub.reservations.repository.structs;

public record StoredWaitlistAcceptOutcome(
    boolean found,
    boolean expiredOnAccept,
    boolean invalidTransition,
    StoredWaitlistEntry entry,
    StoredReservationAggregate beforeReservation,
    StoredReservationAggregate afterReservation
) {
}
