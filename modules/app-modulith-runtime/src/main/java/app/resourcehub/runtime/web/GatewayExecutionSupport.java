package app.resourcehub.runtime.web;

import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.logic.instance.HostRoutingBusiness;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.runtime.config.RuntimeProperties;
import app.resourcehub.shared.api.structs.ErrorDetail;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Clock;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Component;

@Component
public class GatewayExecutionSupport {

    private static final String BEARER_PREFIX = "Bearer ";

    private final RuntimeProperties properties;
    private final Clock clock;

    public GatewayExecutionSupport(RuntimeProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public Clock clock() {
        return clock;
    }

    public GatewayRequest buildGatewayRequest(HttpServletRequest request) {
        String rawHost = firstNonBlank(
            request.getHeader("X-ResourceHub-Tenant-Host"),
            request.getHeader("X-Forwarded-Host"),
            request.getHeader("Host")
        );
        String explicitSlug = request.getHeader("X-Tenant-Slug");
        String path = request.getRequestURI();
        String canonicalHost = HostNormalizationSupport.normalizeForGateway(
            rawHost,
            explicitSlug,
            path,
            properties.getDefaultTenantSlug()
        );

        Map<String, String> headers = new LinkedHashMap<>();
        Enumeration<String> names = request.getHeaderNames();
        if (names != null) {
            while (names.hasMoreElements()) {
                String name = names.nextElement();
                headers.put(name, request.getHeader(name));
            }
        }
        return new GatewayRequest(canonicalHost, path, request.getMethod(), headers, null);
    }

    public String extractBearerToken(HttpServletRequest request) {
        String auth = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (auth == null || !auth.startsWith(BEARER_PREFIX)) {
            return null;
        }
        String token = auth.substring(BEARER_PREFIX.length()).trim();
        return token.isEmpty() ? null : token;
    }

    public ResponseEntity<?> executePlatformPublic(
        HttpServletRequest httpRequest,
        Function<ExecutionContext, ResponseWrapper<?>> action
    ) {
        return executeInternal(httpRequest, false, true, action);
    }

    public ResponseEntity<?> executePlatformAuthenticated(
        HttpServletRequest httpRequest,
        Function<ExecutionContext, ResponseWrapper<?>> action
    ) {
        return executeInternal(httpRequest, true, true, action);
    }

    public ResponseEntity<?> executeTenantPublic(
        HttpServletRequest httpRequest,
        Function<ExecutionContext, ResponseWrapper<?>> action
    ) {
        return executeInternal(httpRequest, false, false, action);
    }

    public ResponseEntity<?> executeTenantAuthenticated(
        HttpServletRequest httpRequest,
        Function<ExecutionContext, ResponseWrapper<?>> action
    ) {
        return executeInternal(httpRequest, true, false, action);
    }

    public ResponseEntity<ResponseWrapper<Void>> translateError(
        HttpServletRequest httpRequest,
        ErrorCode errorCode,
        String message
    ) {
        GatewayRequest gwReq = buildGatewayRequest(httpRequest);
        String reqId = app.resourcehub.gateway.business.B.hostRouting().sanitizeInboundRequest(gwReq).requestId();
        InternalProblem problem = buildProblem(errorCode, message, gwReq.path(), reqId, List.of());
        GatewayResponse<Void> translated = app.resourcehub.gateway.api.A.edgeGateway()
            .handleInternalProblem(gwReq, problem);
        return toResponseEntity(translated);
    }

    private ResponseEntity<?> executeInternal(
        HttpServletRequest httpRequest,
        boolean resolveActor,
        boolean platformOnly,
        Function<ExecutionContext, ResponseWrapper<?>> action
    ) {
        GatewayRequest rawReq = buildGatewayRequest(httpRequest);
        var sanitized = app.resourcehub.gateway.business.B.hostRouting().sanitizeInboundRequest(rawReq);
        String sanitizedReqId = sanitized.requestId();
        GatewayRequest gwReq = new GatewayRequest(
            sanitized.host(),
            sanitized.path(),
            sanitized.method(),
            sanitized.cleanHeaders(),
            sanitized.body()
        );
        String bearerToken = extractBearerToken(httpRequest);

        try {
            OrganizationContext orgContext = null;
            UUID expectedOrgId = null;
            if (!HostRoutingBusiness.PLATFORM_HOST.equals(gwReq.host())) {
                Optional<String> slugOpt = app.resourcehub.gateway.business.B.hostRouting()
                    .extractTenantSlug(gwReq.host());
                if (slugOpt.isPresent()) {
                    Organization org = app.resourcehub.platform.business.B.organization()
                        .findBySlug(slugOpt.get())
                        .orElse(null);
                    if (org != null) {
                        expectedOrgId = org.id();
                        orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());
                    }
                }
            }

            ActorContext actor = null;
            if (resolveActor && bearerToken != null) {
                actor = platformOnly
                    ? app.resourcehub.platform.business.B.platformAuth().validateToken(bearerToken)
                    : app.resourcehub.access.business.B.auth().validateToken(bearerToken);
            }

            Optional<GatewayResponse<Void>> rejected = app.resourcehub.gateway.api.A.edgeGateway()
                .enforcePerimeter(gwReq, actor, expectedOrgId);
            if (rejected.isPresent()) {
                return toResponseEntity(rejected.get());
            }

            ExecutionContext ctx = new ExecutionContext(sanitizedReqId, actor, orgContext, bearerToken, clock);
            ResponseWrapper<?> wrapper = action.apply(ctx);
            GatewayResponse<?> gwResp = app.resourcehub.gateway.api.A.edgeGateway()
                .handleResponse(gwReq, 200, wrapper);
            return toResponseEntity(gwResp);
        } catch (SharedDomainException ex) {
            InternalProblem problem = toProblem(ex, gwReq.path(), sanitizedReqId);
            GatewayResponse<Void> translated = app.resourcehub.gateway.api.A.edgeGateway()
                .handleInternalProblem(gwReq, problem);
            return toResponseEntity(translated);
        } catch (IllegalArgumentException ex) {
            InternalProblem problem = buildProblem(
                ErrorCode.VALIDATION_FAILED,
                ex.getMessage(),
                gwReq.path(),
                sanitizedReqId,
                List.of()
            );
            GatewayResponse<Void> translated = app.resourcehub.gateway.api.A.edgeGateway()
                .handleInternalProblem(gwReq, problem);
            return toResponseEntity(translated);
        }
    }

    public <T> ResponseEntity<ResponseWrapper<T>> toResponseEntity(GatewayResponse<T> response) {
        HttpHeaders headers = new HttpHeaders();
        for (Map.Entry<String, String> entry : response.headers().entrySet()) {
            headers.add(entry.getKey(), entry.getValue());
        }
        return ResponseEntity.status(response.httpStatus())
            .headers(headers)
            .body(response.body());
    }

    private static InternalProblem toProblem(SharedDomainException ex, String path, String requestId) {
        if (ex instanceof app.resourcehub.reservations.business.structs.ReservationsBusinessException resEx) {
            return app.resourcehub.reservations.api.A.appReservations()
                .toInternalProblem(resEx, path, requestId);
        }
        return buildProblem(ex.getErrorCode(), ex.getMessage(), path, requestId, List.of());
    }

    private static InternalProblem buildProblem(
        ErrorCode code,
        String detail,
        String path,
        String requestId,
        List<ErrorDetail> fieldErrors
    ) {
        ErrorCode safeCode = code != null ? code : ErrorCode.INTERNAL_ERROR;
        return new InternalProblem(
            URI.create("https://internal.resourcehub/problems/" + safeCode.name().toLowerCase().replace('_', '-')),
            safeCode.name(),
            mapHttpStatus(safeCode),
            detail != null ? detail : safeCode.name(),
            path != null ? path : "/api/v1",
            safeCode,
            requestId,
            null,
            fieldErrors,
            List.of(),
            List.of()
        );
    }

    private static int mapHttpStatus(ErrorCode code) {
        return switch (code) {
            case VALIDATION_FAILED, MALFORMED_REQUEST -> 400;
            case UNAUTHENTICATED, INVALID_CREDENTIALS, SECURITY_SIGNATURE_INVALID -> 401;
            case SCOPE_VIOLATION, NO_PERMISSION, ORGANIZATION_NOT_ACTIVE -> 403;
            case NOT_FOUND -> 404;
            case ALREADY_EXISTS, TRANSITION_NOT_ALLOWED, AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT,
                BOOKING_CONFLICT, BOOKING_CAPACITY_EXCEEDED, EVENTS_IDEMPOTENCY_IN_PROGRESS -> 409;
            case CATALOG_RESOURCE_NOT_BOOKABLE, CATALOG_HIERARCHY_DEPTH_EXCEEDED, CATALOG_HIERARCHY_CYCLE_DETECTED,
                AVAILABILITY_INVALID_INTERVAL, AVAILABILITY_OUTSIDE_HOURS, AVAILABILITY_RESOURCE_BLOCKED,
                BOOKING_SERIES_LIMIT_EXCEEDED, BOOKING_WAITLIST_FULL, BOOKING_WAITLIST_SLOT_AVAILABLE,
                EVENTS_IDEMPOTENCY_CONFLICT -> 422;
            case RATE_LIMITED -> 429;
            default -> 500;
        };
    }

    private static String firstNonBlank(String... candidates) {
        for (String candidate : candidates) {
            if (candidate != null && !candidate.isBlank()) {
                return candidate;
            }
        }
        return null;
    }

    public record ExecutionContext(
        String requestId,
        ActorContext actor,
        OrganizationContext organizationContext,
        String bearerToken,
        Clock clock
    ) {

        public UUID organizationId() {
            return organizationContext != null ? organizationContext.organizationId() : null;
        }
    }
}
