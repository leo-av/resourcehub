package app.resourcehub.policies.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.util.UUID;

public class PoliciesBusinessException extends SharedDomainException {

    private final UUID policyId;
    private final String policyCode;

    public PoliciesBusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, null, null);
    }

    public PoliciesBusinessException(ErrorCode errorCode, String message, UUID policyId, String policyCode) {
        super(errorCode, message);
        this.policyId = policyId;
        this.policyCode = policyCode;
    }

    public UUID getPolicyId() {
        return policyId;
    }

    public String getPolicyCode() {
        return policyCode;
    }
}
