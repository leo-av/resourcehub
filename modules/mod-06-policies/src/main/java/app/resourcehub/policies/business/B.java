package app.resourcehub.policies.business;

import app.resourcehub.policies.business.logic.instance.PolicyEvaluationBusiness;
import app.resourcehub.policies.business.logic.instance.PolicyRuleBusiness;
import app.resourcehub.policies.repository.R;
import app.resourcehub.resources.business.structs.CatalogResource;
import java.time.Clock;

public final class B {

    private static PolicyRuleBusiness policyRuleBusiness;
    private static PolicyEvaluationBusiness policyEvaluationBusiness;
    private static volatile boolean initialized;

    private B() {
        throw new UnsupportedOperationException("Static XF business injector");
    }

    public static void init() {
        init(Clock.systemUTC());
    }

    public static void init(Clock clock) {
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        java.util.function.Supplier<app.resourcehub.traceability.business.logic.instance.AuditLogBusiness>
            auditSupplier = () -> app.resourcehub.traceability.business.B.isInitialized()
                ? app.resourcehub.traceability.business.B.audit()
                : null;
        policyRuleBusiness = new PolicyRuleBusiness(R.policies(), effectiveClock, auditSupplier);
        policyEvaluationBusiness = new PolicyEvaluationBusiness(R.policies(), effectiveClock);
        policyEvaluationBusiness.registerResourceTypeLookup(resourceId -> {
            if (!app.resourcehub.resources.business.B.isInitialized() || resourceId == null) {
                return null;
            }
            CatalogResource res = app.resourcehub.resources.business.B.resources().getResourceDescriptor(resourceId);
            return res != null ? res.resourceTypeId() : null;
        });
        initialized = true;
    }

    public static boolean isInitialized() {
        return initialized;
    }

    public static PolicyRuleBusiness policyRules() {
        if (policyRuleBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return policyRuleBusiness;
    }

    public static PolicyEvaluationBusiness evaluation() {
        if (policyEvaluationBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return policyEvaluationBusiness;
    }

    public static void terminate() {
        initialized = false;
        policyEvaluationBusiness = null;
        policyRuleBusiness = null;
    }
}
