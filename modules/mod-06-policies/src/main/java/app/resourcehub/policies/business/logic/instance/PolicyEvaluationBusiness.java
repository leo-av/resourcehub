package app.resourcehub.policies.business.logic.instance;

import app.resourcehub.policies.business.structs.HolderBookingHistoryLookup;
import app.resourcehub.policies.business.structs.PenaltyEffect;
import app.resourcehub.policies.business.structs.PoliciesBusinessException;
import app.resourcehub.policies.business.structs.PolicyBookingDecision;
import app.resourcehub.policies.business.structs.PolicyCancellationDecision;
import app.resourcehub.policies.business.structs.PolicyEvaluationTargetLine;
import app.resourcehub.policies.business.structs.PolicyParameters;
import app.resourcehub.policies.business.structs.PolicyRule;
import app.resourcehub.policies.business.structs.PolicyTargetScope;
import app.resourcehub.policies.business.structs.ResourceTypeLookup;
import app.resourcehub.policies.business.utils.PolicyParametersCodecUtils;
import app.resourcehub.policies.repository.logic.local.PolicyRepository;
import app.resourcehub.policies.repository.structs.StoredPenaltyRecord;
import app.resourcehub.policies.repository.structs.StoredPolicyRule;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.PolicyType;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public class PolicyEvaluationBusiness {

    private static final int FULL_REFUND_PERCENTAGE = 100;
    private static final long FUTURE_HORIZON_DAYS = 3650L;

    private final PolicyRepository policyRepository;
    private final Clock clock;
    private volatile HolderBookingHistoryLookup bookingHistoryLookup;
    private volatile ResourceTypeLookup resourceTypeLookup;

    public PolicyEvaluationBusiness(PolicyRepository policyRepository, Clock clock) {
        if (policyRepository == null) {
            throw new IllegalArgumentException("policyRepository must not be null");
        }
        this.policyRepository = policyRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public void registerHolderBookingHistoryLookup(HolderBookingHistoryLookup lookup) {
        this.bookingHistoryLookup = lookup;
    }

    public void registerResourceTypeLookup(ResourceTypeLookup lookup) {
        this.resourceTypeLookup = lookup;
    }

    public PolicyBookingDecision evaluateBooking(
        UUID holderId,
        String holderRole,
        List<PolicyEvaluationTargetLine> lines,
        UUID excludeReservationId
    ) {
        if (holderId == null || lines == null || lines.isEmpty() || !policyRepository.isConfigured()) {
            return PolicyBookingDecision.NONE;
        }
        Instant now = clock.instant();
        List<PolicyRule> activeRules = loadActiveRules();
        List<StoredPenaltyRecord> activePenalties = policyRepository.findActivePenaltiesForHolder(holderId, now);

        for (StoredPenaltyRecord penalty : activePenalties) {
            if (PenaltyEffect.TEMPORARY_RESTRICTION.name().equals(penalty.penaltyEffect())) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_PENALTY_ACTIVE,
                    "Holder has an active temporary restriction penalty (" + penalty.policyId() + ")",
                    penalty.policyId(),
                    null
                );
            }
        }

        int activeQuotaDebitCount = countActiveQuotaDebits(activePenalties, activeRules);

        boolean requiresApproval = false;
        UUID appliedApprovalPolicyId = null;
        int priorityWeight = 0;
        UUID appliedPriorityPolicyId = null;

        for (PolicyEvaluationTargetLine line : lines) {
            UUID resolvedTypeId = resolveResourceTypeId(line);
            List<PolicyRule> applicable = filterApplicableRules(
                activeRules, holderRole, line.resourceId(), resolvedTypeId
            );

            evaluateBookingWindowRules(applicable, line, now);
            evaluateQuotaRules(
                applicable, holderId, line, excludeReservationId, activeQuotaDebitCount, now
            );

            for (PolicyRule rule : applicable) {
                if (rule.policyType() == PolicyType.APPROVAL_RULE
                    && Boolean.TRUE.equals(rule.parameters().requireApproval())) {
                    Integer threshold = rule.parameters().minDurationTriggerMinutes();
                    long lineDurationMin = Duration.between(
                        line.interval().startAt(), line.interval().endAt()
                    ).toMinutes();
                    if (threshold == null || lineDurationMin >= threshold) {
                        requiresApproval = true;
                        if (appliedApprovalPolicyId == null) {
                            appliedApprovalPolicyId = rule.id();
                        }
                    }
                } else if (rule.policyType() == PolicyType.PRIORITY && rule.parameters().priorityWeight() != null) {
                    int w = rule.parameters().priorityWeight();
                    if (appliedPriorityPolicyId == null || w > priorityWeight) {
                        priorityWeight = w;
                        appliedPriorityPolicyId = rule.id();
                    }
                }
            }
        }

        return new PolicyBookingDecision(
            requiresApproval,
            priorityWeight,
            appliedApprovalPolicyId,
            appliedPriorityPolicyId
        );
    }

    public PolicyCancellationDecision evaluateCancellation(
        UUID holderId,
        String holderRole,
        List<PolicyEvaluationTargetLine> lines
    ) {
        if (holderId == null || lines == null || lines.isEmpty() || !policyRepository.isConfigured()) {
            return PolicyCancellationDecision.DEFAULT_FULL_REFUND;
        }
        Instant now = clock.instant();
        List<PolicyRule> activeRules = loadActiveRules();
        Instant earliestStart = lines.stream()
            .map(l -> l.interval().startAt())
            .min(Instant::compareTo)
            .orElse(now);

        int lowestRefund = FULL_REFUND_PERCENTAGE;
        UUID appliedPolicyId = null;

        for (PolicyEvaluationTargetLine line : lines) {
            UUID resolvedTypeId = resolveResourceTypeId(line);
            List<PolicyRule> applicable = filterApplicableRules(
                activeRules, holderRole, line.resourceId(), resolvedTypeId
            );
            for (PolicyRule rule : applicable) {
                if (rule.policyType() != PolicyType.CANCELLATION) {
                    continue;
                }
                PolicyParameters params = rule.parameters();
                if (params.minCancelAdvanceMinutes() != null) {
                    Instant cutoff = earliestStart.minus(params.minCancelAdvanceMinutes(), ChronoUnit.MINUTES);
                    if (now.isAfter(cutoff)) {
                        throw new PoliciesBusinessException(
                            ErrorCode.POLICY_CANCELLATION_WINDOW_EXPIRED,
                            "Policy " + rule.code() + " requires at least "
                                + params.minCancelAdvanceMinutes() + " minutes notice to cancel",
                            rule.id(),
                            rule.code()
                        );
                    }
                }
                if (params.refundPercentage() != null && params.refundPercentage() <= lowestRefund) {
                    lowestRefund = params.refundPercentage();
                    appliedPolicyId = rule.id();
                }
            }
        }
        return new PolicyCancellationDecision(lowestRefund, appliedPolicyId);
    }

    public int resolveWaitlistPriority(
        UUID holderId,
        String holderRole,
        UUID resourceId,
        UUID resourceTypeId
    ) {
        if (holderId == null || resourceId == null || !policyRepository.isConfigured()) {
            return 0;
        }
        UUID effectiveTypeId = resourceTypeId != null
            ? resourceTypeId
            : (resourceTypeLookup != null ? resourceTypeLookup.findResourceTypeId(resourceId) : null);
        List<PolicyRule> applicable = filterApplicableRules(
            loadActiveRules(), holderRole, resourceId, effectiveTypeId
        );
        int maxPriority = 0;
        boolean found = false;
        for (PolicyRule rule : applicable) {
            if (rule.policyType() == PolicyType.PRIORITY && rule.parameters().priorityWeight() != null) {
                int w = rule.parameters().priorityWeight();
                if (!found || w > maxPriority) {
                    maxPriority = w;
                    found = true;
                }
            }
        }
        return maxPriority;
    }

    private void evaluateBookingWindowRules(
        List<PolicyRule> applicable,
        PolicyEvaluationTargetLine line,
        Instant now
    ) {
        Instant startAt = line.interval().startAt();
        Instant endAt = line.interval().endAt();
        long advanceMinutes = Duration.between(now, startAt).toMinutes();
        long durationMinutes = Duration.between(startAt, endAt).toMinutes();

        for (PolicyRule rule : applicable) {
            if (rule.policyType() != PolicyType.BOOKING_WINDOW) {
                continue;
            }
            PolicyParameters p = rule.parameters();
            if (p.minAdvanceMinutes() != null && advanceMinutes < p.minAdvanceMinutes()) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_WINDOW_VIOLATED,
                    "Policy " + rule.code() + " requires at least " + p.minAdvanceMinutes() + " minutes advance",
                    rule.id(),
                    rule.code()
                );
            }
            if (p.maxAdvanceMinutes() != null && advanceMinutes > p.maxAdvanceMinutes()) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_WINDOW_VIOLATED,
                    "Policy " + rule.code() + " limits advance to " + p.maxAdvanceMinutes() + " minutes",
                    rule.id(),
                    rule.code()
                );
            }
            if (p.minDurationMinutes() != null && durationMinutes < p.minDurationMinutes()) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_WINDOW_VIOLATED,
                    "Policy " + rule.code() + " requires duration >= " + p.minDurationMinutes() + " minutes",
                    rule.id(),
                    rule.code()
                );
            }
            if (p.maxDurationMinutes() != null && durationMinutes > p.maxDurationMinutes()) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_WINDOW_VIOLATED,
                    "Policy " + rule.code() + " limits duration to " + p.maxDurationMinutes() + " minutes",
                    rule.id(),
                    rule.code()
                );
            }
        }
    }

    private void evaluateQuotaRules(
        List<PolicyRule> applicable,
        UUID holderId,
        PolicyEvaluationTargetLine line,
        UUID excludeReservationId,
        int activeQuotaDebitCount,
        Instant now
    ) {
        Instant lineStart = line.interval().startAt();
        for (PolicyRule rule : applicable) {
            if (rule.policyType() != PolicyType.QUOTA || rule.parameters().maxActiveReservations() == null) {
                continue;
            }
            int limit = rule.parameters().maxActiveReservations();
            Integer windowHours = rule.parameters().rollingWindowHours();
            List<Instant> existingStarts;
            int maxInWindow;
            if (windowHours != null) {
                Duration window = Duration.ofHours(windowHours);
                Instant searchStart = lineStart.minus(window);
                Instant searchEnd = lineStart.plus(window);
                existingStarts = fetchHistory(holderId, searchStart, searchEnd, excludeReservationId);
                maxInWindow = countMaxInSlidingWindowContainingTarget(existingStarts, lineStart, window);
            } else {
                existingStarts = fetchHistory(
                    holderId, now, now.plus(FUTURE_HORIZON_DAYS, ChronoUnit.DAYS), excludeReservationId
                );
                maxInWindow = existingStarts.size();
            }
            if (maxInWindow + activeQuotaDebitCount + 1 > limit) {
                throw new PoliciesBusinessException(
                    ErrorCode.POLICY_QUOTA_EXCEEDED,
                    "Policy " + rule.code() + " limits active reservations to " + limit,
                    rule.id(),
                    rule.code()
                );
            }
        }
    }

    static int countMaxInSlidingWindowContainingTarget(
        List<Instant> existingStarts,
        Instant targetStart,
        Duration window
    ) {
        if (existingStarts == null || existingStarts.isEmpty()) {
            return 0;
        }
        List<Instant> candidates = new ArrayList<>();
        for (Instant t : existingStarts) {
            if (!t.isBefore(targetStart.minus(window)) && !t.isAfter(targetStart.plus(window))) {
                candidates.add(t);
            }
        }
        if (candidates.isEmpty()) {
            return 0;
        }
        Collections.sort(candidates);
        int maxCount = 0;
        for (Instant anchor : candidates) {
            Instant winEnd = anchor.plus(window);
            if (targetStart.isBefore(anchor) || targetStart.isAfter(winEnd)) {
                continue;
            }
            int count = countInsideClosedWindow(candidates, anchor, winEnd);
            maxCount = Math.max(maxCount, count);
        }
        Instant targetLowerStart = targetStart.minus(window);
        int lowerCount = countInsideClosedWindow(candidates, targetLowerStart, targetStart);
        int upperCount = countInsideClosedWindow(candidates, targetStart, targetStart.plus(window));
        return Math.max(maxCount, Math.max(lowerCount, upperCount));
    }

    private static int countInsideClosedWindow(List<Instant> sorted, Instant start, Instant end) {
        int count = 0;
        for (Instant t : sorted) {
            if (!t.isBefore(start) && !t.isAfter(end)) {
                count++;
            }
        }
        return count;
    }

    private List<Instant> fetchHistory(
        UUID holderId,
        Instant windowStart,
        Instant windowEnd,
        UUID excludeReservationId
    ) {
        HolderBookingHistoryLookup lookup = bookingHistoryLookup;
        if (lookup == null) {
            return List.of();
        }
        List<Instant> found = lookup.findActiveBookingStartInstants(
            holderId, windowStart, windowEnd, excludeReservationId
        );
        return found != null ? found : List.of();
    }

    private int countActiveQuotaDebits(List<StoredPenaltyRecord> penalties, List<PolicyRule> activeRules) {
        int debits = 0;
        for (StoredPenaltyRecord p : penalties) {
            if (!PenaltyEffect.QUOTA_DEBIT.name().equals(p.penaltyEffect())) {
                continue;
            }
            int weight = activeRules.stream()
                .filter(r -> r.id().equals(p.policyId()) && r.parameters().quotaDebitCount() != null)
                .mapToInt(r -> r.parameters().quotaDebitCount())
                .findFirst()
                .orElse(1);
            debits += Math.max(1, weight);
        }
        return debits;
    }

    private List<PolicyRule> loadActiveRules() {
        List<StoredPolicyRule> rows = policyRepository.findActivePolicies();
        List<PolicyRule> rules = new ArrayList<>(rows.size());
        for (StoredPolicyRule row : rows) {
            PolicyType type = PolicyType.valueOf(row.policyType());
            rules.add(new PolicyRule(
                row.id(),
                row.code(),
                row.name(),
                type,
                PolicyTargetScope.valueOf(row.targetScope()),
                row.targetId(),
                row.appliesToRole(),
                PolicyParametersCodecUtils.fromJson(type, row.parametersJson()),
                row.version(),
                row.active(),
                row.createdByUserId(),
                row.createdAt(),
                row.updatedAt()
            ));
        }
        return rules;
    }

    private static List<PolicyRule> filterApplicableRules(
        List<PolicyRule> allActive,
        String holderRole,
        UUID resourceId,
        UUID resourceTypeId
    ) {
        List<PolicyRule> applicable = new ArrayList<>();
        for (PolicyRule rule : allActive) {
            if (rule.appliesToRole() != null
                && (holderRole == null || !rule.appliesToRole().equalsIgnoreCase(holderRole))) {
                continue;
            }
            boolean scopeMatches = rule.targetScope() == PolicyTargetScope.ORGANIZATION
                || (rule.targetScope() == PolicyTargetScope.RESOURCE_TYPE
                    && Objects.equals(rule.targetId(), resourceTypeId))
                || (rule.targetScope() == PolicyTargetScope.RESOURCE
                    && Objects.equals(rule.targetId(), resourceId));
            if (scopeMatches) {
                applicable.add(rule);
            }
        }
        return applicable;
    }

    private UUID resolveResourceTypeId(PolicyEvaluationTargetLine line) {
        if (line.resourceTypeId() != null) {
            return line.resourceTypeId();
        }
        ResourceTypeLookup lookup = resourceTypeLookup;
        return (lookup != null && line.resourceId() != null) ? lookup.findResourceTypeId(line.resourceId()) : null;
    }
}
