package app.resourcehub.policies.business.structs;

import app.resourcehub.shared.business.structs.PolicyType;
import java.util.UUID;

public record CreatePolicyCommand(
    String code,
    String name,
    PolicyType policyType,
    PolicyTargetScope targetScope,
    UUID targetId,
    String appliesToRole,
    PolicyParameters parameters
) {
}
