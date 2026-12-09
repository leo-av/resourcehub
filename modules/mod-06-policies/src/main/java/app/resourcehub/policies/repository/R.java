package app.resourcehub.policies.repository;

import app.resourcehub.policies.repository.logic.local.PolicyRepository;
import javax.sql.DataSource;

public final class R {

    private static PolicyRepository policyRepository;

    private R() {
        throw new UnsupportedOperationException("Static XF repository injector");
    }

    public static void init() {
        policyRepository = new PolicyRepository();
    }

    public static void init(DataSource dataSource) {
        policyRepository = dataSource != null ? new PolicyRepository(dataSource) : new PolicyRepository();
    }

    public static PolicyRepository policies() {
        if (policyRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return policyRepository;
    }

    public static void terminate() {
        policyRepository = null;
    }
}
