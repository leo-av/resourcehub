package app.resourcehub.platform.api;

import app.resourcehub.platform.api.logic.services.ConsoleOrganizationSettingsService;
import app.resourcehub.platform.api.logic.services.ErrorCatalogService;
import app.resourcehub.platform.api.logic.services.PlatformAuditService;
import app.resourcehub.platform.api.logic.services.PlatformAuthService;
import app.resourcehub.platform.api.logic.services.PlatformOrganizationService;

public final class A {

    private static ErrorCatalogService errorCatalogService;
    private static PlatformAuthService platformAuthService;
    private static PlatformOrganizationService platformOrganizationService;
    private static PlatformAuditService platformAuditService;
    private static ConsoleOrganizationSettingsService consoleOrganizationSettingsService;

    private A() {
        throw new UnsupportedOperationException("Static XF api injector");
    }

    public static void init() {
        errorCatalogService = new ErrorCatalogService();
        platformAuthService = new PlatformAuthService();
        platformOrganizationService = new PlatformOrganizationService();
        platformAuditService = new PlatformAuditService();
        consoleOrganizationSettingsService = new ConsoleOrganizationSettingsService();
    }

    public static ErrorCatalogService errorCatalog() {
        if (errorCatalogService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return errorCatalogService;
    }

    public static PlatformAuthService platformAuth() {
        if (platformAuthService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return platformAuthService;
    }

    public static PlatformOrganizationService platformOrganizations() {
        if (platformOrganizationService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return platformOrganizationService;
    }

    public static PlatformAuditService platformAudit() {
        if (platformAuditService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return platformAuditService;
    }

    public static ConsoleOrganizationSettingsService consoleOrgSettings() {
        if (consoleOrganizationSettingsService == null) {
            throw new IllegalStateException("A.init() has not been called");
        }
        return consoleOrganizationSettingsService;
    }

    public static void terminate() {
        errorCatalogService = null;
        platformAuthService = null;
        platformOrganizationService = null;
        platformAuditService = null;
        consoleOrganizationSettingsService = null;
    }
}
