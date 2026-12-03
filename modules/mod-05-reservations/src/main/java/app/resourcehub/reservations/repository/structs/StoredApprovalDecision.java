package app.resourcehub.reservations.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredApprovalDecision(
    UUID id,
    UUID reservationId,
    UUID approverUserId,
    String approverScope,
    String decision,
    String reason,
    Instant decidedAt
) {
}
