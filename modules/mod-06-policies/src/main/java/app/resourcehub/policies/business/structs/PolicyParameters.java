package app.resourcehub.policies.business.structs;

public record PolicyParameters(
    Integer minAdvanceMinutes,
    Integer maxAdvanceMinutes,
    Integer minDurationMinutes,
    Integer maxDurationMinutes,
    Integer maxActiveReservations,
    Integer rollingWindowHours,
    Integer minCancelAdvanceMinutes,
    Integer refundPercentage,
    Integer priorityWeight,
    Boolean requireApproval,
    Integer minDurationTriggerMinutes,
    PenaltyEffect penaltyEffect,
    Integer restrictionDurationHours,
    Integer quotaDebitCount,
    Long penaltyAmountMinor,
    String currencyCode,
    Integer noShowThreshold
) {

    public static PolicyParameters bookingWindow(
        Integer minAdvanceMinutes,
        Integer maxAdvanceMinutes,
        Integer minDurationMinutes,
        Integer maxDurationMinutes
    ) {
        return new PolicyParameters(
            minAdvanceMinutes,
            maxAdvanceMinutes,
            minDurationMinutes,
            maxDurationMinutes,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public static PolicyParameters quota(int maxActiveReservations, Integer rollingWindowHours) {
        return new PolicyParameters(
            null,
            null,
            null,
            null,
            maxActiveReservations,
            rollingWindowHours,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public static PolicyParameters cancellation(int minCancelAdvanceMinutes, int refundPercentage) {
        return new PolicyParameters(
            null,
            null,
            null,
            null,
            null,
            null,
            minCancelAdvanceMinutes,
            refundPercentage,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public static PolicyParameters priority(int priorityWeight) {
        return new PolicyParameters(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            priorityWeight,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public static PolicyParameters approvalRule(boolean requireApproval, Integer minDurationTriggerMinutes) {
        return new PolicyParameters(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            requireApproval,
            minDurationTriggerMinutes,
            null,
            null,
            null,
            null,
            null,
            null
        );
    }

    public static PolicyParameters penalty(
        PenaltyEffect penaltyEffect,
        Integer restrictionDurationHours,
        Integer quotaDebitCount,
        Long penaltyAmountMinor,
        String currencyCode,
        Integer noShowThreshold
    ) {
        return new PolicyParameters(
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            penaltyEffect,
            restrictionDurationHours,
            quotaDebitCount,
            penaltyAmountMinor,
            currencyCode,
            noShowThreshold
        );
    }
}
