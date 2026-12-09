package app.resourcehub.policies;

import app.resourcehub.policies.business.logic.instance.PolicyEvaluationBusiness;
import app.resourcehub.policies.business.logic.instance.PolicyRuleBusiness;
import app.resourcehub.policies.business.structs.CreatePolicyCommand;
import app.resourcehub.policies.business.structs.PoliciesBusinessException;
import app.resourcehub.policies.business.structs.PenaltyEffect;
import app.resourcehub.policies.business.structs.PolicyBookingDecision;
import app.resourcehub.policies.business.structs.PolicyCancellationDecision;
import app.resourcehub.policies.business.structs.PolicyEvaluationTargetLine;
import app.resourcehub.policies.business.structs.PolicyPage;
import app.resourcehub.policies.business.structs.PolicyParameters;
import app.resourcehub.policies.business.structs.PolicyRule;
import app.resourcehub.policies.business.structs.PolicyTargetScope;
import app.resourcehub.policies.business.structs.UpdatePolicyCommand;
import app.resourcehub.policies.repository.logic.local.PolicyRepository;
import app.resourcehub.policies.repository.structs.StoredPenaltyRecord;
import app.resourcehub.policies.repository.structs.StoredPolicyRule;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.PolicyType;
import app.resourcehub.shared.business.structs.TimeInterval;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-065 & TT-066 [PRU-01] — Motor Determinista de 6 Políticas + Reglas OPEN-01")
class PolicyEngineBusinessTest {

    private static final Instant NOW = Instant.parse("2027-04-01T10:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(NOW, ZoneOffset.UTC);
    private static final UUID ORG_ID = UUID.fromString("0196a000-0001-7000-8000-000000000001");
    private static final UUID TYPE_ROOM_ID = UUID.fromString("0196a000-0002-7000-8000-000000000002");
    private static final UUID ROOM_A_ID = UUID.fromString("0196a000-0003-7000-8000-000000000003");
    private static final UUID HOLDER_ID = UUID.fromString("0196a000-0004-7000-8000-000000000004");
    private static final UUID ADMIN_ID = UUID.fromString("0196a000-0005-7000-8000-000000000005");
    private static final UUID MANAGER_ID = UUID.fromString("0196a000-0006-7000-8000-000000000006");

    private InMemoryPolicyRepository repository;
    private PolicyRuleBusiness ruleBusiness;
    private PolicyEvaluationBusiness evaluationBusiness;

    @BeforeEach
    void setUp() {
        repository = new InMemoryPolicyRepository();
        ruleBusiness = new PolicyRuleBusiness(repository, FIXED_CLOCK, () -> null);
        evaluationBusiness = new PolicyEvaluationBusiness(repository, FIXED_CLOCK);
    }

    @Test
    @DisplayName("ESC-POL-01: CRUD [Solo AD] escritura vs MG lectura y validaciones estructurales por tipo")
    void shouldEnforceAdminOnlyMutationsManagerReadAndValidation() {
        ActorContext admin = actor(ADMIN_ID, "AD", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext manager = actor(MANAGER_ID, "MG", OperationalScope.AMB_03_MANAGEMENT);

        PoliciesBusinessException mgEx = catchThrowableOfType(
            () -> ruleBusiness.createPolicy(
                manager,
                new CreatePolicyCommand(
                    "POL-WIN-ORG", "Ventana Org", PolicyType.BOOKING_WINDOW,
                    PolicyTargetScope.ORGANIZATION, null, null,
                    PolicyParameters.bookingWindow(60, 10080, 30, 240)
                ),
                "req-pol-mg"
            ),
            PoliciesBusinessException.class
        );
        assertThat(mgEx).isNotNull();
        assertThat(mgEx.getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        PolicyRule created = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "pol-win-org", "Ventana Org", PolicyType.BOOKING_WINDOW,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.bookingWindow(60, 10080, 30, 240)
            ),
            "req-pol-create"
        );
        assertThat(created.code()).isEqualTo("POL-WIN-ORG");
        assertThat(created.version()).isEqualTo(1);
        assertThat(created.active()).isTrue();

        PolicyPage pageByManager = ruleBusiness.listPolicies(manager, 1, 10);
        assertThat(pageByManager.totalItems()).isEqualTo(1L);
        assertThat(ruleBusiness.getPolicy(manager, created.id()).id()).isEqualTo(created.id());

        PolicyRule updated = ruleBusiness.updatePolicy(
            admin,
            created.id(),
            new UpdatePolicyCommand(
                "Ventana Org Ajustada",
                PolicyParameters.bookingWindow(120, 4320, 30, 180),
                true
            ),
            "req-pol-upd"
        );
        assertThat(updated.version()).isEqualTo(2);
        assertThat(updated.parameters().minAdvanceMinutes()).isEqualTo(120);

        PoliciesBusinessException dupEx = catchThrowableOfType(
            () -> ruleBusiness.createPolicy(
                admin,
                new CreatePolicyCommand(
                    "POL-WIN-ORG", "Duplicada", PolicyType.PRIORITY,
                    PolicyTargetScope.ORGANIZATION, null, null,
                    PolicyParameters.priority(10)
                ),
                "req-pol-dup"
            ),
            PoliciesBusinessException.class
        );
        assertThat(dupEx.getErrorCode()).isEqualTo(ErrorCode.ALREADY_EXISTS);

        PoliciesBusinessException badTarget = catchThrowableOfType(
            () -> ruleBusiness.createPolicy(
                admin,
                new CreatePolicyCommand(
                    "POL-BAD", "Scope mismatch", PolicyType.PRIORITY,
                    PolicyTargetScope.RESOURCE, null, null,
                    PolicyParameters.priority(10)
                ),
                "req-pol-bad"
            ),
            PoliciesBusinessException.class
        );
        assertThat(badTarget.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("ESC-POL-02 [OPEN-01]: BOOKING_WINDOW aplica intersección conjuntiva más restrictiva ORG vs RESOURCE")
    void shouldApplyMostRestrictiveConjunctiveIntersectionForBookingWindow() {
        ActorContext admin = actor(ADMIN_ID, "AD", OperationalScope.AMB_03_MANAGEMENT);
        PolicyRule orgRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-WIN-GLOBAL", "Ventana Global", PolicyType.BOOKING_WINDOW,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.bookingWindow(30, 10080, 30, 240)
            ),
            "req-w1"
        );
        PolicyRule resRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-WIN-ROOM", "Ventana Sala", PolicyType.BOOKING_WINDOW,
                PolicyTargetScope.RESOURCE, ROOM_A_ID, "US",
                PolicyParameters.bookingWindow(180, 4320, 60, 120)
            ),
            "req-w2"
        );

        PolicyEvaluationTargetLine tooSoonLine = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID, new TimeInterval(NOW.plusSeconds(3600), NOW.plusSeconds(7200)), 1
        );
        PoliciesBusinessException soonEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateBooking(HOLDER_ID, "US", List.of(tooSoonLine), null),
            PoliciesBusinessException.class
        );
        assertThat(soonEx).isNotNull();
        assertThat(soonEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_WINDOW_VIOLATED);
        assertThat(soonEx.getPolicyId()).isEqualTo(resRule.id());

        PolicyEvaluationTargetLine tooLongForOrgAndRes = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID,
            new TimeInterval(NOW.plusSeconds(14400), NOW.plusSeconds(14400 + 300 * 60L)), 1
        );
        PoliciesBusinessException durEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateBooking(HOLDER_ID, "US", List.of(tooLongForOrgAndRes), null),
            PoliciesBusinessException.class
        );
        assertThat(durEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_WINDOW_VIOLATED);
        assertThat(durEx.getPolicyId()).isIn(orgRule.id(), resRule.id());

        PolicyEvaluationTargetLine validLine = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID,
            new TimeInterval(NOW.plusSeconds(14400), NOW.plusSeconds(14400 + 90 * 60L)), 1
        );
        PolicyBookingDecision ok = evaluationBusiness.evaluateBooking(HOLDER_ID, "US", List.of(validLine), null);
        assertThat(ok.requiresApproval()).isFalse();
    }

    @Test
    @DisplayName("ESC-POL-03 [OPEN-01 / AC-018]: QUOTA evalúa ventana móvil exacta y suma débitos activos")
    void shouldEvaluateExactSlidingWindowQuotaAndQuotaDebits() {
        ActorContext admin = actor(ADMIN_ID, "AD", OperationalScope.AMB_03_MANAGEMENT);
        PolicyRule quotaRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-QUOTA-SEM", "Max 2 por semana móvil", PolicyType.QUOTA,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.quota(2, 168)
            ),
            "req-q1"
        );

        Instant day2 = NOW.plusSeconds(2 * 86400L);
        Instant day3 = NOW.plusSeconds(3 * 86400L);
        Instant day5 = NOW.plusSeconds(5 * 86400L);
        Instant day12 = NOW.plusSeconds(12 * 86400L);

        evaluationBusiness.registerHolderBookingHistoryLookup((holderId, winStart, winEnd, excludeId) ->
            List.of(day2, day3).stream()
                .filter(t -> !t.isBefore(winStart) && !t.isAfter(winEnd))
                .toList()
        );

        PoliciesBusinessException sameWeekEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateBooking(
                HOLDER_ID,
                "US",
                List.of(new PolicyEvaluationTargetLine(
                    ROOM_A_ID, TYPE_ROOM_ID, new TimeInterval(day5, day5.plusSeconds(3600)), 1
                )),
                null
            ),
            PoliciesBusinessException.class
        );
        assertThat(sameWeekEx).isNotNull();
        assertThat(sameWeekEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_QUOTA_EXCEEDED);
        assertThat(sameWeekEx.getPolicyId()).isEqualTo(quotaRule.id());

        PolicyBookingDecision nextWeekOk = evaluationBusiness.evaluateBooking(
            HOLDER_ID,
            "US",
            List.of(new PolicyEvaluationTargetLine(
                ROOM_A_ID, TYPE_ROOM_ID, new TimeInterval(day12, day12.plusSeconds(3600)), 1
            )),
            null
        );
        assertThat(nextWeekOk).isNotNull();

        // Débito activo QUOTA_DEBIT consume cupo en la ventana vigente
        repository.insertPenaltyRecord(new StoredPenaltyRecord(
            UUID.randomUUID(), HOLDER_ID, UUID.randomUUID(), quotaRule.id(),
            PenaltyEffect.QUOTA_DEBIT.name(), "ACTIVE",
            NOW.minusSeconds(3600), NOW.plusSeconds(20 * 86400L),
            null, null, null, null, null, NOW.minusSeconds(3600)
        ));
        evaluationBusiness.registerHolderBookingHistoryLookup((holderId, winStart, winEnd, excludeId) ->
            List.of(day12.plusSeconds(7200)).stream()
                .filter(t -> !t.isBefore(winStart) && !t.isAfter(winEnd))
                .toList()
        );
        PoliciesBusinessException debitEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateBooking(
                HOLDER_ID,
                "US",
                List.of(new PolicyEvaluationTargetLine(
                    ROOM_A_ID, TYPE_ROOM_ID, new TimeInterval(day12, day12.plusSeconds(3600)), 1
                )),
                null
            ),
            PoliciesBusinessException.class
        );
        assertThat(debitEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_QUOTA_EXCEEDED);
    }

    @Test
    @DisplayName("ESC-POL-04 & ESC-POL-05: PENALTY, APPROVAL_RULE, PRIORITY y CANCELLATION conjuntivos")
    void shouldEvaluatePenaltyApprovalPriorityAndCancellationRules() {
        ActorContext admin = actor(ADMIN_ID, "AD", OperationalScope.AMB_03_MANAGEMENT);
        PolicyRule penaltyRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-PEN-BAN", "Restricción temporal No-Show", PolicyType.PENALTY,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.penalty(PenaltyEffect.TEMPORARY_RESTRICTION, 72, null, null, null, 1)
            ),
            "req-p1"
        );
        PolicyRule approvalRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-APR-LONG", "Aprobación > 90m", PolicyType.APPROVAL_RULE,
                PolicyTargetScope.RESOURCE_TYPE, TYPE_ROOM_ID, null,
                PolicyParameters.approvalRule(true, 90)
            ),
            "req-a1"
        );
        PolicyRule priorityRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-PRIO-VIP", "Prioridad US", PolicyType.PRIORITY,
                PolicyTargetScope.ORGANIZATION, null, "US",
                PolicyParameters.priority(50)
            ),
            "req-pr1"
        );
        PolicyRule cancelRule = ruleBusiness.createPolicy(
            admin,
            new CreatePolicyCommand(
                "POL-CANC-2H", "Cancelación >= 120m", PolicyType.CANCELLATION,
                PolicyTargetScope.ORGANIZATION, null, null,
                PolicyParameters.cancellation(120, 50)
            ),
            "req-c1"
        );

        PolicyEvaluationTargetLine longLine = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID,
            new TimeInterval(NOW.plusSeconds(7200), NOW.plusSeconds(7200 + 120 * 60L)), 1
        );
        PolicyBookingDecision decision = evaluationBusiness.evaluateBooking(
            HOLDER_ID, "US", List.of(longLine), null
        );
        assertThat(decision.requiresApproval()).isTrue();
        assertThat(decision.appliedApprovalPolicyId()).isEqualTo(approvalRule.id());
        assertThat(decision.priorityWeight()).isEqualTo(50);
        assertThat(decision.appliedPriorityPolicyId()).isEqualTo(priorityRule.id());
        assertThat(evaluationBusiness.resolveWaitlistPriority(HOLDER_ID, "US", ROOM_A_ID, TYPE_ROOM_ID))
            .isEqualTo(50);

        // Cancelación con 180 min de antelación pasa y devuelve 50% reembolso
        PolicyEvaluationTargetLine farLine = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID,
            new TimeInterval(NOW.plusSeconds(180 * 60L), NOW.plusSeconds(240 * 60L)), 1
        );
        PolicyCancellationDecision cancelOk = evaluationBusiness.evaluateCancellation(
            HOLDER_ID, "US", List.of(farLine)
        );
        assertThat(cancelOk.refundPercentage()).isEqualTo(50);
        assertThat(cancelOk.appliedCancellationPolicyId()).isEqualTo(cancelRule.id());

        // Cancelación con 30 min de antelación falla con 500603
        PolicyEvaluationTargetLine lateLine = new PolicyEvaluationTargetLine(
            ROOM_A_ID, TYPE_ROOM_ID,
            new TimeInterval(NOW.plusSeconds(30 * 60L), NOW.plusSeconds(90 * 60L)), 1
        );
        PoliciesBusinessException cancelEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateCancellation(HOLDER_ID, "US", List.of(lateLine)),
            PoliciesBusinessException.class
        );
        assertThat(cancelEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_CANCELLATION_WINDOW_EXPIRED);
        assertThat(cancelEx.getPolicyId()).isEqualTo(cancelRule.id());

        // Penalización activa TEMPERARY_RESTRICTION bloquea cualquier nueva reserva con 500604
        repository.insertPenaltyRecord(new StoredPenaltyRecord(
            UUID.randomUUID(), HOLDER_ID, UUID.randomUUID(), penaltyRule.id(),
            PenaltyEffect.TEMPORARY_RESTRICTION.name(), "ACTIVE",
            NOW.minusSeconds(600), NOW.plusSeconds(72 * 3600L),
            null, null, null, null, null, NOW.minusSeconds(600)
        ));
        PoliciesBusinessException penEx = catchThrowableOfType(
            () -> evaluationBusiness.evaluateBooking(HOLDER_ID, "US", List.of(farLine), null),
            PoliciesBusinessException.class
        );
        assertThat(penEx.getErrorCode()).isEqualTo(ErrorCode.POLICY_PENALTY_ACTIVE);
        assertThat(penEx.getPolicyId()).isEqualTo(penaltyRule.id());
    }

    private static ActorContext actor(UUID id, String role, OperationalScope scope) {
        return new ActorContext(id, ORG_ID, ActorType.USER, role, scope, null, Set.of());
    }

    private static final class InMemoryPolicyRepository extends PolicyRepository {

        private final Map<UUID, StoredPolicyRule> rules = new LinkedHashMap<>();
        private final List<StoredPenaltyRecord> penalties = new ArrayList<>();

        @Override
        public boolean isConfigured() {
            return true;
        }

        @Override
        public StoredPolicyRule insertPolicy(StoredPolicyRule rule) {
            rules.put(rule.id(), rule);
            return rule;
        }

        @Override
        public Optional<StoredPolicyRule> updatePolicy(
            UUID policyId,
            String name,
            String parametersJson,
            boolean active,
            int expectedVersion,
            Instant updatedAt
        ) {
            StoredPolicyRule existing = rules.get(policyId);
            if (existing == null || existing.version() != expectedVersion) {
                return Optional.empty();
            }
            StoredPolicyRule updated = new StoredPolicyRule(
                existing.id(),
                existing.code(),
                name,
                existing.policyType(),
                existing.targetScope(),
                existing.targetId(),
                existing.appliesToRole(),
                parametersJson,
                existing.version() + 1,
                active,
                existing.createdByUserId(),
                existing.createdAt(),
                updatedAt
            );
            rules.put(policyId, updated);
            return Optional.of(updated);
        }

        @Override
        public Optional<StoredPolicyRule> findPolicyById(UUID policyId) {
            return Optional.ofNullable(rules.get(policyId));
        }

        @Override
        public Optional<StoredPolicyRule> findPolicyByCode(String code) {
            return rules.values().stream().filter(r -> r.code().equals(code)).findFirst();
        }

        @Override
        public long countAllPolicies() {
            return rules.size();
        }

        @Override
        public List<StoredPolicyRule> findAllPolicies(int limit, int offset) {
            return rules.values().stream().skip(offset).limit(limit).toList();
        }

        @Override
        public List<StoredPolicyRule> findActivePolicies() {
            return rules.values().stream().filter(StoredPolicyRule::active).toList();
        }

        @Override
        public StoredPenaltyRecord insertPenaltyRecord(StoredPenaltyRecord record) {
            penalties.add(record);
            return record;
        }

        @Override
        public List<StoredPenaltyRecord> findActivePenaltiesForHolder(UUID holderId, Instant now) {
            return penalties.stream()
                .filter(p -> p.holderId().equals(holderId))
                .filter(p -> "ACTIVE".equals(p.status()))
                .filter(p -> !p.effectiveFrom().isAfter(now))
                .filter(p -> p.effectiveUntil() == null || p.effectiveUntil().isAfter(now))
                .toList();
        }
    }
}
