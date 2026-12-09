package app.resourcehub.policies.business.structs;

import app.resourcehub.shared.business.structs.PolicyType;
import java.time.Instant;
import java.util.UUID;

public record PolicyRule(
    UUID id,
    String code,
    String name,
    PolicyType policyType,
    PolicyTargetScope targetScope,
    UUID targetId,
    String appliesToRole,
    PolicyParameters parameters,
    int version,
    boolean active,
    UUID createdByUserId,
    Instant createdAt,
    Instant updatedAt
) {
}
