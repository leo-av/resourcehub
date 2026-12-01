package app.resourcehub.reservations.business.structs;

public record BackOfficeReservation(
    Reservation reservation,
    ReservationActorSummary requesterSummary,
    ReservationActorSummary holderSummary
) {
}
