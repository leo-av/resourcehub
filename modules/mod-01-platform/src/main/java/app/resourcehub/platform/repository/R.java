package app.resourcehub.platform.repository;

import app.resourcehub.platform.repository.base.TenantConnectionRouter;
import app.resourcehub.platform.repository.logic.local.ErrorCatalogRepository;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAdminRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.logic.local.ProvisioningStepRepository;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.TenantRouterPolicy;
import java.time.Clock;
import javax.sql.DataSource;

public final class R {

    private static OrganizationRepository organizationRepository;
    private static ErrorCatalogRepository errorCatalogRepository;
    private static OrgSettingsRepository orgSettingsRepository;
    private static ProvisioningStepRepository provisioningStepRepository;
    private static PlatformAdminRepository platformAdminRepository;
    private static PlatformAuditRepository platformAuditRepository;
    private static TenantDatabaseAdminRepository tenantDatabaseAdminRepository;
    private static TenantConnectionRepository tenantConnectionRepository;

    private R() {
        throw new UnsupportedOperationException("Static XF repository injector");
    }

    public static void init() {
        organizationRepository = new OrganizationRepository();
        errorCatalogRepository = new ErrorCatalogRepository();
        orgSettingsRepository = new OrgSettingsRepository();
        provisioningStepRepository = new ProvisioningStepRepository();
        platformAdminRepository = new PlatformAdminRepository();
        platformAuditRepository = new PlatformAuditRepository();
        tenantDatabaseAdminRepository = new TenantDatabaseAdminRepository();
        tenantConnectionRepository = new TenantConnectionRepository();
    }

    public static void init(DataSource dataSource) {
        init(dataSource, null, null, null);
    }

    public static void init(
        DataSource dataSource,
        String baseAdminJdbcUrl,
        String adminUsername,
        String adminPassword
    ) {
        OrganizationRepository orgRepo = new OrganizationRepository(dataSource);
        TenantConnectionRouter router = new TenantConnectionRouter(
            TenantRouterPolicy.defaults(),
            baseAdminJdbcUrl,
            adminUsername,
            adminPassword,
            Clock.systemUTC()
        );
        init(
            orgRepo,
            new ErrorCatalogRepository(dataSource),
            new OrgSettingsRepository(dataSource),
            new ProvisioningStepRepository(dataSource),
            new PlatformAdminRepository(dataSource),
            new PlatformAuditRepository(dataSource),
            new TenantDatabaseAdminRepository(
                baseAdminJdbcUrl, adminUsername, adminPassword, adminUsername
            ),
            new TenantConnectionRepository(router, orgRepo)
        );
    }

    public static void init(
        OrganizationRepository customOrganizationRepository,
        ErrorCatalogRepository customErrorCatalogRepository,
        OrgSettingsRepository customOrgSettingsRepository,
        ProvisioningStepRepository customProvisioningStepRepository,
        PlatformAdminRepository customPlatformAdminRepository,
        PlatformAuditRepository customPlatformAuditRepository,
        TenantDatabaseAdminRepository customTenantDatabaseAdminRepository
    ) {
        init(
            customOrganizationRepository,
            customErrorCatalogRepository,
            customOrgSettingsRepository,
            customProvisioningStepRepository,
            customPlatformAdminRepository,
            customPlatformAuditRepository,
            customTenantDatabaseAdminRepository,
            new TenantConnectionRepository()
        );
    }

    public static void init(
        OrganizationRepository customOrganizationRepository,
        ErrorCatalogRepository customErrorCatalogRepository,
        OrgSettingsRepository customOrgSettingsRepository,
        ProvisioningStepRepository customProvisioningStepRepository,
        PlatformAdminRepository customPlatformAdminRepository,
        PlatformAuditRepository customPlatformAuditRepository,
        TenantDatabaseAdminRepository customTenantDatabaseAdminRepository,
        TenantConnectionRepository customTenantConnectionRepository
    ) {
        organizationRepository = customOrganizationRepository;
        errorCatalogRepository = customErrorCatalogRepository;
        orgSettingsRepository = customOrgSettingsRepository;
        provisioningStepRepository = customProvisioningStepRepository;
        platformAdminRepository = customPlatformAdminRepository;
        platformAuditRepository = customPlatformAuditRepository;
        tenantDatabaseAdminRepository = customTenantDatabaseAdminRepository;
        tenantConnectionRepository = customTenantConnectionRepository;
    }

    public static OrganizationRepository organization() {
        if (organizationRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return organizationRepository;
    }

    public static ErrorCatalogRepository errorCatalog() {
        if (errorCatalogRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return errorCatalogRepository;
    }

    public static OrgSettingsRepository orgSettings() {
        if (orgSettingsRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return orgSettingsRepository;
    }

    public static ProvisioningStepRepository provisioningStep() {
        if (provisioningStepRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return provisioningStepRepository;
    }

    public static PlatformAdminRepository platformAdmin() {
        if (platformAdminRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return platformAdminRepository;
    }

    public static PlatformAuditRepository platformAudit() {
        if (platformAuditRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return platformAuditRepository;
    }

    public static TenantDatabaseAdminRepository tenantDbAdmin() {
        if (tenantDatabaseAdminRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return tenantDatabaseAdminRepository;
    }

    public static TenantConnectionRepository tenantConnection() {
        if (tenantConnectionRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return tenantConnectionRepository;
    }

    public static void terminate() {
        if (tenantConnectionRepository != null) {
            tenantConnectionRepository.closeAll();
        }
        organizationRepository = null;
        errorCatalogRepository = null;
        orgSettingsRepository = null;
        provisioningStepRepository = null;
        platformAdminRepository = null;
        platformAuditRepository = null;
        tenantDatabaseAdminRepository = null;
        tenantConnectionRepository = null;
    }
}
