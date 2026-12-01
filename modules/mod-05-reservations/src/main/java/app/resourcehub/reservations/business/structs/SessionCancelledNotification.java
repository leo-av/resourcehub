package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record SessionCancelledNotification(
    UUID reservationId,
    UUID holderUserId,
    UUID sessionResourceId,
    Instant sessionStartAt,
    Instant sessionEndAt,
    String reason
) {
}
