package app.resourcehub.platform.business;

import app.resourcehub.platform.business.logic.instance.ErrorCatalogBusiness;
import app.resourcehub.platform.business.logic.instance.MultiTenantJobBusiness;
import app.resourcehub.platform.business.logic.instance.MultiTenantMigrationBusiness;
import app.resourcehub.platform.business.logic.instance.OrgSettingsBusiness;
import app.resourcehub.platform.business.logic.instance.OrganizationBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuditBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuthBusiness;
import app.resourcehub.platform.business.logic.instance.ProvisioningBusiness;
import app.resourcehub.platform.business.structs.InitialTenantAdminSeed;
import app.resourcehub.platform.business.structs.ProvisioningStepCode;
import app.resourcehub.platform.repository.R;
import java.time.Clock;
import java.util.function.Consumer;

public final class B {

    private static OrganizationBusiness organizationBusiness;
    private static ErrorCatalogBusiness errorCatalogBusiness;
    private static OrgSettingsBusiness orgSettingsBusiness;
    private static PlatformAuditBusiness platformAuditBusiness;
    private static PlatformAuthBusiness platformAuthBusiness;
    private static ProvisioningBusiness provisioningBusiness;
    private static MultiTenantMigrationBusiness multiTenantMigrationBusiness;
    private static MultiTenantJobBusiness multiTenantJobBusiness;

    private B() {
        throw new UnsupportedOperationException("Static XF business injector");
    }

    public static void init() {
        init(Clock.systemUTC(), null, null);
    }

    public static void init(
        Clock clock,
        Consumer<InitialTenantAdminSeed> initialAdminCreator,
        Consumer<ProvisioningStepCode> stepFailureHook
    ) {
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        platformAuditBusiness = new PlatformAuditBusiness(R.platformAudit(), effectiveClock);
        organizationBusiness = new OrganizationBusiness(
            R.organization(),
            R.tenantDbAdmin(),
            R.tenantConnection(),
            platformAuditBusiness,
            effectiveClock
        );
        errorCatalogBusiness = new ErrorCatalogBusiness(R.errorCatalog());
        orgSettingsBusiness = new OrgSettingsBusiness(R.orgSettings(), effectiveClock);
        platformAuthBusiness = new PlatformAuthBusiness(R.platformAdmin(), platformAuditBusiness, effectiveClock);
        provisioningBusiness = new ProvisioningBusiness(
            R.organization(),
            R.provisioningStep(),
            R.tenantDbAdmin(),
            platformAuditBusiness,
            initialAdminCreator,
            stepFailureHook,
            effectiveClock
        );
        multiTenantMigrationBusiness = new MultiTenantMigrationBusiness(
            R.organization(),
            R.tenantDbAdmin(),
            platformAuditBusiness,
            effectiveClock
        );
        multiTenantJobBusiness = new MultiTenantJobBusiness(
            R.organization(),
            R.tenantConnection(),
            platformAuditBusiness,
            effectiveClock
        );
    }

    public static boolean isInitialized() {
        return organizationBusiness != null && orgSettingsBusiness != null;
    }

    public static OrganizationBusiness organization() {
        if (organizationBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return organizationBusiness;
    }

    public static ErrorCatalogBusiness errorCatalog() {
        if (errorCatalogBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return errorCatalogBusiness;
    }

    public static OrgSettingsBusiness orgSettings() {
        if (orgSettingsBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return orgSettingsBusiness;
    }

    public static PlatformAuditBusiness platformAudit() {
        if (platformAuditBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return platformAuditBusiness;
    }

    public static PlatformAuthBusiness platformAuth() {
        if (platformAuthBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return platformAuthBusiness;
    }

    public static ProvisioningBusiness provisioning() {
        if (provisioningBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return provisioningBusiness;
    }

    public static MultiTenantMigrationBusiness multiTenantMigration() {
        if (multiTenantMigrationBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return multiTenantMigrationBusiness;
    }

    public static MultiTenantJobBusiness jobs() {
        if (multiTenantJobBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return multiTenantJobBusiness;
    }

    public static void terminate() {
        organizationBusiness = null;
        errorCatalogBusiness = null;
        orgSettingsBusiness = null;
        platformAuditBusiness = null;
        platformAuthBusiness = null;
        provisioningBusiness = null;
        multiTenantMigrationBusiness = null;
        multiTenantJobBusiness = null;
    }
}
