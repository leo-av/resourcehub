package app.resourcehub.reservations.repository.structs;

public record StoredConflictingReservationLine(
    StoredReservation reservation,
    StoredReservationLine line
) {
}
