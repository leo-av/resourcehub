package app.resourcehub.reservations.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredWaitlistEntry(
    UUID id,
    UUID resourceId,
    UUID holderId,
    UUID requesterId,
    Instant startAt,
    Instant endAt,
    int requestedUnits,
    int priorityScore,
    String promotionMode,
    String status,
    UUID offeredReservationId,
    Instant offerExpiresAt,
    Instant createdAt,
    Instant updatedAt
) {
}
