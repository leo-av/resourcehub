package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record ForcedBlockCancellationNotification(
    UUID blockId,
    UUID blockedResourceId,
    UUID reservationId,
    UUID holderId,
    Instant blockStartAt,
    Instant blockEndAt,
    String reason
) {
}
