package app.resourcehub.gateway.business.logic.instance;

import app.resourcehub.gateway.business.structs.GatewayBusinessException;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.gateway.business.structs.GatewaySanitizedRequest;
import app.resourcehub.gateway.business.structs.ResolvedTenantHost;
import app.resourcehub.gateway.repository.logic.local.OrgStatusCacheRepository;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

public class HostRoutingBusiness {

    public static final String PLATFORM_HOST = "platform.resourcehub.app";
    public static final String TENANT_DOMAIN_SUFFIX = ".resourcehub.app";
    private static final String REQUEST_ID_HEADER = "X-Request-Id";
    private static final Pattern SAFE_REQUEST_ID = Pattern.compile("^[A-Za-z0-9._-]{1,128}$");
    private static final Pattern SAFE_SLUG = Pattern.compile("^[a-z0-9-]{1,63}$");
    private static final String INTERNAL_HEADER_PREFIX = "x-internal-";
    private static final Set<String> BLOCKED_EXACT_HEADERS = Set.of(
        "x-original-problem",
        "x-problem-details"
    );

    private final OrgStatusCacheRepository orgStatusCacheRepository;

    public HostRoutingBusiness() {
        this(null);
    }

    public HostRoutingBusiness(OrgStatusCacheRepository orgStatusCacheRepository) {
        this.orgStatusCacheRepository = orgStatusCacheRepository;
    }

    public GatewaySanitizedRequest sanitizeInboundRequest(GatewayRequest request) {
        if (request == null) {
            throw new GatewayBusinessException(ErrorCode.MALFORMED_REQUEST, "GatewayRequest must not be null");
        }
        Map<String, String> cleaned = new LinkedHashMap<>();
        String candidateRequestId = null;

        for (Map.Entry<String, String> entry : request.headers().entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            String lower = key.toLowerCase(Locale.ROOT);
            if (lower.equals("x-request-id")) {
                candidateRequestId = entry.getValue();
                continue;
            }
            if (lower.startsWith(INTERNAL_HEADER_PREFIX) || BLOCKED_EXACT_HEADERS.contains(lower)) {
                continue;
            }
            if (entry.getValue() != null) {
                cleaned.put(key, entry.getValue());
            }
        }

        String effectiveRequestId = normalizeRequestId(candidateRequestId);
        cleaned.put(REQUEST_ID_HEADER, effectiveRequestId);

        return new GatewaySanitizedRequest(
            request.host(),
            request.path(),
            request.method(),
            effectiveRequestId,
            cleaned,
            request.body()
        );
    }

    public String normalizeRequestId(String candidate) {
        if (candidate != null && SAFE_REQUEST_ID.matcher(candidate).matches()) {
            return candidate;
        }
        return UuidV7Utils.generate().toString();
    }

    public boolean isHostResolutionConfigured() {
        return orgStatusCacheRepository != null && orgStatusCacheRepository.isConfigured();
    }

    public boolean isPlatformHost(String rawHost) {
        return PLATFORM_HOST.equals(normalizeHost(rawHost));
    }

    public Optional<String> extractTenantSlug(String rawHost) {
        String normalized = normalizeHost(rawHost);
        if (normalized == null || PLATFORM_HOST.equals(normalized) || !normalized.endsWith(TENANT_DOMAIN_SUFFIX)) {
            return Optional.empty();
        }
        String candidate = normalized.substring(0, normalized.length() - TENANT_DOMAIN_SUFFIX.length());
        if (!SAFE_SLUG.matcher(candidate).matches()) {
            return Optional.empty();
        }
        return Optional.of(candidate);
    }

    public ResolvedTenantHost resolveTenantHost(String rawHost) {
        if (isPlatformHost(rawHost)) {
            return new ResolvedTenantHost(null, null, true);
        }
        String slug = extractTenantSlug(rawHost)
            .orElseThrow(() -> new GatewayBusinessException(
                ErrorCode.NOT_FOUND,
                "Unknown tenant host"
            ));
        if (!isHostResolutionConfigured()) {
            throw new GatewayBusinessException(ErrorCode.NOT_FOUND, "Host lookup is not configured");
        }
        CachedOrganizationHost cached = orgStatusCacheRepository.findBySlug(slug)
            .orElseThrow(() -> new GatewayBusinessException(
                ErrorCode.NOT_FOUND,
                "Organization host not found"
            ));
        if (!"ACTIVE".equals(cached.status())) {
            throw new GatewayBusinessException(
                ErrorCode.ORGANIZATION_NOT_ACTIVE,
                "Organization host is not operational: " + cached.status()
            );
        }
        return new ResolvedTenantHost(cached.organizationId(), cached.slug(), false);
    }

    private static String normalizeHost(String rawHost) {
        if (rawHost == null || rawHost.isBlank()) {
            return null;
        }
        String lower = rawHost.trim().toLowerCase(Locale.ROOT);
        int colon = lower.indexOf(':');
        return colon >= 0 ? lower.substring(0, colon) : lower;
    }
}
