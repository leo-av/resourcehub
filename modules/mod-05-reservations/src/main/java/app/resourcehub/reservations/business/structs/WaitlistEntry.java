package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record WaitlistEntry(
    UUID id,
    UUID resourceId,
    UUID holderId,
    UUID requesterId,
    Instant startAt,
    Instant endAt,
    int requestedUnits,
    int priorityScore,
    WaitlistPromotionMode promotionMode,
    WaitlistStatus status,
    UUID offeredReservationId,
    Instant offerExpiresAt,
    Instant createdAt,
    Instant updatedAt
) {
}
