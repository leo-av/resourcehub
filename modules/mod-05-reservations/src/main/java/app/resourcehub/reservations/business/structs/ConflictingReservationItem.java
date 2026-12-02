package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record ConflictingReservationItem(
    UUID reservationId,
    UUID holderId,
    ReservationStatus status,
    UUID resourceId,
    Instant startAt,
    Instant endAt,
    int requestedUnits
) {
}
