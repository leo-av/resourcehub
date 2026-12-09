package app.resourcehub.policies.business.structs;

import java.util.UUID;

public record PolicyBookingDecision(
    boolean requiresApproval,
    int priorityWeight,
    UUID appliedApprovalPolicyId,
    UUID appliedPriorityPolicyId
) {

    public static final PolicyBookingDecision NONE = new PolicyBookingDecision(false, 0, null, null);
}
