package app.resourcehub.platform.repository;

import app.resourcehub.platform.repository.logic.local.ErrorCatalogRepository;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAdminRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.logic.local.ProvisioningStepRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import javax.sql.DataSource;

public final class R {

    private static OrganizationRepository organizationRepository;
    private static ErrorCatalogRepository errorCatalogRepository;
    private static OrgSettingsRepository orgSettingsRepository;
    private static ProvisioningStepRepository provisioningStepRepository;
    private static PlatformAdminRepository platformAdminRepository;
    private static PlatformAuditRepository platformAuditRepository;
    private static TenantDatabaseAdminRepository tenantDatabaseAdminRepository;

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
        init(
            new OrganizationRepository(dataSource),
            new ErrorCatalogRepository(dataSource),
            new OrgSettingsRepository(dataSource),
            new ProvisioningStepRepository(dataSource),
            new PlatformAdminRepository(dataSource),
            new PlatformAuditRepository(dataSource),
            new TenantDatabaseAdminRepository(
                baseAdminJdbcUrl, adminUsername, adminPassword, adminUsername
            )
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
        organizationRepository = customOrganizationRepository;
        errorCatalogRepository = customErrorCatalogRepository;
        orgSettingsRepository = customOrgSettingsRepository;
        provisioningStepRepository = customProvisioningStepRepository;
        platformAdminRepository = customPlatformAdminRepository;
        platformAuditRepository = customPlatformAuditRepository;
        tenantDatabaseAdminRepository = customTenantDatabaseAdminRepository;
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

    public static void terminate() {
        organizationRepository = null;
        errorCatalogRepository = null;
        orgSettingsRepository = null;
        provisioningStepRepository = null;
        platformAdminRepository = null;
        platformAuditRepository = null;
        tenantDatabaseAdminRepository = null;
    }
}
