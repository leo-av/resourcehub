package app.resourcehub.runtime.web;

import app.resourcehub.gateway.business.logic.instance.HostRoutingBusiness;
import java.util.Locale;
import java.util.regex.Pattern;

public final class HostNormalizationSupport {

    private static final String LOCALHOST_SUFFIX = ".localhost";
    private static final Pattern SAFE_SLUG = Pattern.compile("^[a-z0-9-]{1,63}$");

    private HostNormalizationSupport() {
        throw new UnsupportedOperationException("Utility class");
    }

    public static String normalizeForGateway(
        String rawHost,
        String explicitTenantSlug,
        String requestPath,
        String defaultTenantSlug
    ) {
        String host = stripPort(rawHost);
        if (host != null) {
            if (HostRoutingBusiness.PLATFORM_HOST.equals(host) || "platform.localhost".equals(host)) {
                return HostRoutingBusiness.PLATFORM_HOST;
            }
            if (host.endsWith(HostRoutingBusiness.TENANT_DOMAIN_SUFFIX)) {
                return host;
            }
            if (host.endsWith(LOCALHOST_SUFFIX)) {
                String slug = host.substring(0, host.length() - LOCALHOST_SUFFIX.length());
                if ("platform".equals(slug)) {
                    return HostRoutingBusiness.PLATFORM_HOST;
                }
                if (SAFE_SLUG.matcher(slug).matches()) {
                    return slug + HostRoutingBusiness.TENANT_DOMAIN_SUFFIX;
                }
            }
        }

        if (explicitTenantSlug != null) {
            String cleanSlug = explicitTenantSlug.trim().toLowerCase(Locale.ROOT);
            if ("platform".equals(cleanSlug)) {
                return HostRoutingBusiness.PLATFORM_HOST;
            }
            if (SAFE_SLUG.matcher(cleanSlug).matches()) {
                return cleanSlug + HostRoutingBusiness.TENANT_DOMAIN_SUFFIX;
            }
        }

        if (isPlatformPath(requestPath)) {
            return HostRoutingBusiness.PLATFORM_HOST;
        }

        String fallbackSlug = (defaultTenantSlug == null || defaultTenantSlug.isBlank())
            ? "resourcehub-demo"
            : defaultTenantSlug.trim().toLowerCase(Locale.ROOT);
        return fallbackSlug + HostRoutingBusiness.TENANT_DOMAIN_SUFFIX;
    }

    public static boolean isPlatformPath(String path) {
        if (path == null) {
            return false;
        }
        String trimmed = path.trim();
        return "/api/v1/error-catalog".equals(trimmed)
            || "/api/v1/platform/error-catalog".equals(trimmed)
            || "/api/v1/auth/login".equals(trimmed)
            || "/api/v1/organizations".equals(trimmed)
            || trimmed.startsWith("/api/v1/organizations/")
            || "/api/v1/audit-logs".equals(trimmed)
            || trimmed.startsWith("/api/v1/platform/");
    }

    private static String stripPort(String rawHost) {
        if (rawHost == null || rawHost.isBlank()) {
            return null;
        }
        String first = rawHost.split(",")[0].trim().toLowerCase(Locale.ROOT);
        int colon = first.indexOf(':');
        return colon >= 0 ? first.substring(0, colon) : first;
    }
}
