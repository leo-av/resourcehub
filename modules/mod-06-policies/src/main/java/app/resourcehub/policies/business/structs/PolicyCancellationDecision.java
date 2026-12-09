package app.resourcehub.policies.business.structs;

import java.util.UUID;

public record PolicyCancellationDecision(
    int refundPercentage,
    UUID appliedCancellationPolicyId
) {

    public static final PolicyCancellationDecision DEFAULT_FULL_REFUND = new PolicyCancellationDecision(100, null);
}
