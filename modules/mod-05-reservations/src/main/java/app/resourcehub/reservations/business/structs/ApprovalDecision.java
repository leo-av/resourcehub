package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Instant;
import java.util.UUID;

public record ApprovalDecision(
    UUID id,
    UUID reservationId,
    UUID approverUserId,
    OperationalScope approverScope,
    ApprovalDecisionType decision,
    String reason,
    Instant decidedAt
) {
}
