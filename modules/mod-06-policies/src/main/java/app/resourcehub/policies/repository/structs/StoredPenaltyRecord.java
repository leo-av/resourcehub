package app.resourcehub.policies.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredPenaltyRecord(
    UUID id,
    UUID holderId,
    UUID reservationId,
    UUID policyId,
    String penaltyEffect,
    String status,
    Instant effectiveFrom,
    Instant effectiveUntil,
    Long penaltyAmountMinor,
    String currencyCode,
    UUID revokedByUserId,
    String revocationReason,
    Instant revokedAt,
    Instant createdAt
) {
}
