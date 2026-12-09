package app.resourcehub.policies.business.logic.instance;

import app.resourcehub.access.business.B;
import app.resourcehub.access.business.logic.instance.AuthorizationBusiness;
import app.resourcehub.access.business.structs.AccessBusinessException;
import app.resourcehub.policies.business.structs.CreatePolicyCommand;
import app.resourcehub.policies.business.structs.PenaltyEffect;
import app.resourcehub.policies.business.structs.PoliciesBusinessException;
import app.resourcehub.policies.business.structs.PolicyPage;
import app.resourcehub.policies.business.structs.PolicyParameters;
import app.resourcehub.policies.business.structs.PolicyRule;
import app.resourcehub.policies.business.structs.PolicyTargetScope;
import app.resourcehub.policies.business.structs.UpdatePolicyCommand;
import app.resourcehub.policies.business.utils.PolicyParametersCodecUtils;
import app.resourcehub.policies.repository.logic.local.PolicyRepository;
import app.resourcehub.policies.repository.structs.StoredPolicyRule;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.PolicyType;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import app.resourcehub.traceability.business.logic.instance.AuditLogBusiness;
import app.resourcehub.traceability.business.structs.AuditOutcome;
import app.resourcehub.traceability.business.structs.RecordAuditCommand;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

public class PolicyRuleBusiness {

    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_CODE_LEN = 60;
    private static final int MAX_NAME_LEN = 150;
    private static final Set<String> VALID_ROLES = Set.of("US", "EM", "MG", "AD");
    private static final String OP_POLICY_CREATE = "POLICY_CREATE";
    private static final String OP_POLICY_UPDATE = "POLICY_UPDATE";
    private static final AuthorizationBusiness DEFAULT_AUTHZ = new AuthorizationBusiness();

    private final PolicyRepository policyRepository;
    private final Clock clock;
    private final Supplier<AuditLogBusiness> auditBusinessSupplier;

    public PolicyRuleBusiness(
        PolicyRepository policyRepository,
        Clock clock,
        Supplier<AuditLogBusiness> auditBusinessSupplier
    ) {
        if (policyRepository == null) {
            throw new IllegalArgumentException("policyRepository must not be null");
        }
        this.policyRepository = policyRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.auditBusinessSupplier = auditBusinessSupplier != null ? auditBusinessSupplier : () -> null;
    }

    public PolicyRule createPolicy(ActorContext actor, CreatePolicyCommand command, String correlationId) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        try {
            assertConsoleOperation(actor, true);
            validateCreateCommand(command);
            String normalizedCode = command.code().trim().toUpperCase(Locale.ROOT);
            if (policyRepository.findPolicyByCode(normalizedCode).isPresent()) {
                throw new PoliciesBusinessException(
                    ErrorCode.ALREADY_EXISTS,
                    "Policy code already exists: " + normalizedCode
                );
            }
            Instant now = clock.instant();
            String normalizedRole = normalizeRole(command.appliesToRole());
            StoredPolicyRule toInsert = new StoredPolicyRule(
                UuidV7Utils.generate(),
                normalizedCode,
                command.name().trim(),
                command.policyType().name(),
                command.targetScope().name(),
                command.targetId(),
                normalizedRole,
                PolicyParametersCodecUtils.toJson(command.policyType(), command.parameters()),
                1,
                true,
                actor.userId(),
                now,
                now
            );
            StoredPolicyRule inserted = policyRepository.insertPolicy(toInsert);
            PolicyRule created = mapToDomain(inserted);
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_POLICY_CREATE,
                created.id(),
                actor,
                "{\"policyCode\":\"" + escapeJson(created.code())
                    + "\",\"policyType\":\"" + created.policyType().name()
                    + "\",\"targetScope\":\"" + created.targetScope().name() + "\"}"
            );
            return created;
        } catch (PoliciesBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, OP_POLICY_CREATE, null, actor, ex);
            throw ex;
        }
    }

    public PolicyRule updatePolicy(
        ActorContext actor,
        UUID policyId,
        UpdatePolicyCommand command,
        String correlationId
    ) {
        String effectiveCorrelationId = resolveCorrelationId(correlationId);
        try {
            assertConsoleOperation(actor, true);
            if (policyId == null || command == null) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "policyId and update command must not be null"
                );
            }
            StoredPolicyRule existing = policyRepository.findPolicyById(policyId)
                .orElseThrow(() -> new PoliciesBusinessException(ErrorCode.NOT_FOUND, "Policy not found"));
            PolicyType policyType = PolicyType.valueOf(existing.policyType());
            String newName = command.name() != null ? command.name().trim() : existing.name();
            if (newName.isEmpty() || newName.length() > MAX_NAME_LEN) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "Policy name must be non-blank and <= 150 characters"
                );
            }
            PolicyParameters newParams = command.parameters() != null
                ? command.parameters()
                : PolicyParametersCodecUtils.fromJson(policyType, existing.parametersJson());
            validateParameters(policyType, newParams);
            boolean newActive = command.active() != null ? command.active() : existing.active();
            Instant now = clock.instant();
            StoredPolicyRule updated = policyRepository.updatePolicy(
                policyId,
                newName,
                PolicyParametersCodecUtils.toJson(policyType, newParams),
                newActive,
                existing.version(),
                now
            ).orElseThrow(() -> new PoliciesBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Concurrent modification detected while updating policy"
            ));
            PolicyRule result = mapToDomain(updated);
            recordAcceptedAudit(
                effectiveCorrelationId,
                OP_POLICY_UPDATE,
                result.id(),
                actor,
                "{\"policyCode\":\"" + escapeJson(result.code())
                    + "\",\"version\":" + result.version()
                    + ",\"active\":" + result.active() + "}"
            );
            return result;
        } catch (PoliciesBusinessException ex) {
            recordRejectedAudit(effectiveCorrelationId, OP_POLICY_UPDATE, policyId, actor, ex);
            throw ex;
        }
    }

    public PolicyRule getPolicy(ActorContext actor, UUID policyId) {
        assertConsoleOperation(actor, false);
        if (policyId == null) {
            throw new PoliciesBusinessException(ErrorCode.VALIDATION_FAILED, "policyId must not be null");
        }
        return policyRepository.findPolicyById(policyId)
            .map(PolicyRuleBusiness::mapToDomain)
            .orElseThrow(() -> new PoliciesBusinessException(ErrorCode.NOT_FOUND, "Policy not found"));
    }

    public PolicyPage listPolicies(ActorContext actor, int page, int size) {
        assertConsoleOperation(actor, false);
        if (page < 1 || size < 1 || size > MAX_PAGE_SIZE) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Pagination parameters must satisfy page >= 1 and 1 <= size <= 100"
            );
        }
        long total = policyRepository.countAllPolicies();
        int offset = (page - 1) * size;
        List<PolicyRule> items = total == 0
            ? List.of()
            : policyRepository.findAllPolicies(size, offset).stream()
                .map(PolicyRuleBusiness::mapToDomain)
                .toList();
        int totalPages = total == 0 ? 0 : (int) ((total + size - 1) / size);
        return new PolicyPage(items, page, size, total, totalPages);
    }

    static PolicyRule mapToDomain(StoredPolicyRule row) {
        PolicyType type = PolicyType.valueOf(row.policyType());
        return new PolicyRule(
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
        );
    }

    private static void validateCreateCommand(CreatePolicyCommand command) {
        if (command == null
            || isBlank(command.code())
            || command.code().trim().length() > MAX_CODE_LEN
            || isBlank(command.name())
            || command.name().trim().length() > MAX_NAME_LEN
            || command.policyType() == null
            || command.targetScope() == null) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Mandatory policy fields (code, name, policyType, targetScope) are missing or invalid"
            );
        }
        if (command.targetScope() == PolicyTargetScope.ORGANIZATION && command.targetId() != null) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "ORGANIZATION policy must not specify targetId"
            );
        }
        if (command.targetScope() != PolicyTargetScope.ORGANIZATION && command.targetId() == null) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                command.targetScope() + " policy requires a non-null targetId"
            );
        }
        if (command.appliesToRole() != null) {
            String normalizedRole = command.appliesToRole().trim().toUpperCase(Locale.ROOT);
            if (!VALID_ROLES.contains(normalizedRole)) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "Unsupported appliesToRole: " + command.appliesToRole()
                );
            }
        }
        validateParameters(command.policyType(), command.parameters());
    }

    private static void validateParameters(PolicyType type, PolicyParameters p) {
        if (p == null) {
            throw new PoliciesBusinessException(ErrorCode.VALIDATION_FAILED, "Policy parameters must not be null");
        }
        if (type == PolicyType.BOOKING_WINDOW) {
            validateBookingWindowParams(p);
        } else if (type == PolicyType.QUOTA) {
            if (p.maxActiveReservations() == null || p.maxActiveReservations() < 0
                || (p.rollingWindowHours() != null && p.rollingWindowHours() < 1)) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "QUOTA requires maxActiveReservations >= 0 and rollingWindowHours >= 1 when set"
                );
            }
        } else if (type == PolicyType.CANCELLATION) {
            if (p.minCancelAdvanceMinutes() == null || p.minCancelAdvanceMinutes() < 0
                || p.refundPercentage() == null || p.refundPercentage() < 0 || p.refundPercentage() > 100) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "CANCELLATION requires minCancelAdvanceMinutes >= 0 and refundPercentage in [0, 100]"
                );
            }
        } else if (type == PolicyType.PRIORITY) {
            if (p.priorityWeight() == null) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "PRIORITY requires priorityWeight"
                );
            }
        } else if (type == PolicyType.APPROVAL_RULE) {
            if (p.requireApproval() == null
                || (p.minDurationTriggerMinutes() != null && p.minDurationTriggerMinutes() < 1)) {
                throw new PoliciesBusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    "APPROVAL_RULE requires requireApproval and minDurationTriggerMinutes >= 1 when set"
                );
            }
        } else if (type == PolicyType.PENALTY) {
            validatePenaltyParams(p);
        }
    }

    private static void validateBookingWindowParams(PolicyParameters p) {
        if (p.minAdvanceMinutes() == null
            && p.maxAdvanceMinutes() == null
            && p.minDurationMinutes() == null
            && p.maxDurationMinutes() == null) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "BOOKING_WINDOW requires at least one advance or duration boundary"
            );
        }
        if ((p.minAdvanceMinutes() != null && p.minAdvanceMinutes() < 0)
            || (p.maxAdvanceMinutes() != null && p.maxAdvanceMinutes() < 1)
            || (p.minDurationMinutes() != null && p.minDurationMinutes() < 1)
            || (p.maxDurationMinutes() != null && p.maxDurationMinutes() < 1)) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "BOOKING_WINDOW limits must be positive (minAdvanceMinutes >= 0)"
            );
        }
        if (p.minAdvanceMinutes() != null && p.maxAdvanceMinutes() != null
            && p.minAdvanceMinutes() > p.maxAdvanceMinutes()) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "minAdvanceMinutes must be <= maxAdvanceMinutes"
            );
        }
        if (p.minDurationMinutes() != null && p.maxDurationMinutes() != null
            && p.minDurationMinutes() > p.maxDurationMinutes()) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "minDurationMinutes must be <= maxDurationMinutes"
            );
        }
    }

    private static void validatePenaltyParams(PolicyParameters p) {
        if (p.penaltyEffect() == null
            || (p.noShowThreshold() != null && p.noShowThreshold() < 1)) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "PENALTY requires penaltyEffect and noShowThreshold >= 1 when set"
            );
        }
        if (p.penaltyEffect() == PenaltyEffect.TEMPORARY_RESTRICTION
            && (p.restrictionDurationHours() == null || p.restrictionDurationHours() < 1)) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "TEMPORARY_RESTRICTION requires restrictionDurationHours >= 1"
            );
        }
        if (p.penaltyEffect() == PenaltyEffect.CHARGE
            && (p.penaltyAmountMinor() == null || p.penaltyAmountMinor() < 0
                || isBlank(p.currencyCode()) || p.currencyCode().trim().length() != 3)) {
            throw new PoliciesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "CHARGE requires non-negative penaltyAmountMinor and 3-letter ISO currencyCode"
            );
        }
    }

    private static void assertConsoleOperation(ActorContext actor, boolean adminOnly) {
        AuthorizationBusiness authz = B.isInitialized() ? B.authorization() : DEFAULT_AUTHZ;
        try {
            authz.assertConsoleOperation(actor, adminOnly);
        } catch (AccessBusinessException ex) {
            throw new PoliciesBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    private void recordAcceptedAudit(
        String correlationId,
        String operationCode,
        UUID targetEntityId,
        ActorContext actor,
        String detailsJson
    ) {
        AuditLogBusiness auditBusiness = auditBusinessSupplier.get();
        if (auditBusiness == null || actor == null) {
            return;
        }
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            "POLICY_RULE",
            targetEntityId,
            actor.actorType(),
            actor.userId(),
            null,
            actor.actorRole(),
            actor.operationalScope(),
            AuditOutcome.ACCEPTED,
            null,
            null,
            detailsJson
        ));
    }

    private void recordRejectedAudit(
        String correlationId,
        String operationCode,
        UUID targetEntityId,
        ActorContext actor,
        PoliciesBusinessException ex
    ) {
        if (actor == null || actor.actorType() == ActorType.PLATFORM_ADMIN) {
            return;
        }
        AuditLogBusiness auditBusiness = auditBusinessSupplier.get();
        if (auditBusiness == null) {
            return;
        }
        String detailsJson = "{\"operation\":\"" + operationCode
            + "\",\"errorCode\":\"" + ex.getErrorCode().name()
            + "\",\"message\":\"" + escapeJson(ex.getMessage()) + "\"}";
        auditBusiness.recordAuditInAutonomousTx(new RecordAuditCommand(
            correlationId,
            operationCode,
            "POLICY_RULE",
            targetEntityId,
            actor.actorType(),
            actor.userId(),
            null,
            actor.actorRole(),
            actor.operationalScope(),
            AuditOutcome.REJECTED,
            ex.getErrorCode().name(),
            ex.getPolicyId() != null ? ex.getPolicyId().toString() : ex.getErrorCode().name(),
            detailsJson
        ));
    }

    private static String normalizeRole(String role) {
        return role == null ? null : role.trim().toUpperCase(Locale.ROOT);
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static String resolveCorrelationId(String correlationId) {
        return isBlank(correlationId) ? UuidV7Utils.generate().toString() : correlationId.trim();
    }

    private static String escapeJson(String value) {
        return value == null ? "" : value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
