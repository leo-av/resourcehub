package app.resourcehub.policies.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredPolicyRule(
    UUID id,
    String code,
    String name,
    String policyType,
    String targetScope,
    UUID targetId,
    String appliesToRole,
    String parametersJson,
    int version,
    boolean active,
    UUID createdByUserId,
    Instant createdAt,
    Instant updatedAt
) {
}
