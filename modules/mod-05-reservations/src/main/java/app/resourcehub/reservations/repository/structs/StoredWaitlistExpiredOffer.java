package app.resourcehub.reservations.repository.structs;

public record StoredWaitlistExpiredOffer(
    StoredWaitlistEntry expiredEntry,
    StoredReservation expiredReservation
) {
}
