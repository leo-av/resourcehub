package app.resourcehub.platform;

import app.resourcehub.platform.api.A;
import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.InitialTenantAdminSeed;
import app.resourcehub.platform.business.structs.ProvisioningStepCode;
import app.resourcehub.platform.repository.R;
import java.time.Clock;
import java.util.function.Consumer;
import javax.sql.DataSource;

public final class XF {

    private XF() {
        throw new UnsupportedOperationException("Utility XF architecture entry point");
    }

    public static void init() {
        R.init();
        B.init();
        A.init();
    }

    public static void init(DataSource dataSource) {
        R.init(dataSource);
        B.init();
        A.init();
    }

    public static void init(
        DataSource dataSource,
        String baseAdminJdbcUrl,
        String adminUsername,
        String adminPassword,
        Clock clock,
        Consumer<InitialTenantAdminSeed> initialAdminCreator,
        Consumer<ProvisioningStepCode> stepFailureHook
    ) {
        R.init(dataSource, baseAdminJdbcUrl, adminUsername, adminPassword);
        B.init(clock, initialAdminCreator, stepFailureHook);
        A.init();
    }

    public static void terminate() {
        A.terminate();
        B.terminate();
        R.terminate();
    }
}
