package app.resourcehub.platform.api.logic.services;

import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.PlatformOrganizationDetail;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public class PlatformOrganizationService {

    public ResponseWrapper<PlatformOrganizationDetail> createOrganization(
        ActorContext actor,
        CreateOrganizationCommand command,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        PlatformOrganizationDetail detail = B.provisioning().createAndProvision(actor, command, effectiveRequestId);
        return ResponseWrapper.ok("OK", detail, effectiveRequestId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<PageResponse<Organization>> listOrganizations(
        ActorContext actor,
        int page,
        int size,
        String requestId,
        Clock clock
    ) {
        List<Organization> all = B.organization().listOrganizations(actor);
        int effectivePage = page <= 0 ? 1 : page;
        int effectiveSize = size <= 0 ? 20 : Math.min(size, 100);
        int from = Math.min((effectivePage - 1) * effectiveSize, all.size());
        int to = Math.min(from + effectiveSize, all.size());
        int totalPages = all.isEmpty() ? 0 : (int) ((all.size() + effectiveSize - 1) / effectiveSize);
        PageResponse<Organization> payload = new PageResponse<>(
            all.subList(from, to),
            effectivePage,
            effectiveSize,
            all.size(),
            totalPages
        );
        return ResponseWrapper.ok("OK", payload, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<PlatformOrganizationDetail> getOrganization(
        ActorContext actor,
        UUID organizationId,
        String requestId,
        Clock clock
    ) {
        PlatformOrganizationDetail detail = B.provisioning().getOrganizationDetail(actor, organizationId);
        return ResponseWrapper.ok("OK", detail, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<PlatformOrganizationDetail> resumeProvisioning(
        ActorContext actor,
        UUID organizationId,
        CreateOrganizationCommand adminSeedOverride,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        PlatformOrganizationDetail detail = B.provisioning().resumeProvisioning(
            actor,
            organizationId,
            adminSeedOverride,
            effectiveRequestId
        );
        return ResponseWrapper.ok("OK", detail, effectiveRequestId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<Organization> suspendOrganization(
        ActorContext actor,
        UUID organizationId,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        Organization updated = B.organization().suspendOrganization(actor, organizationId, effectiveRequestId);
        return ResponseWrapper.ok("OK", updated, effectiveRequestId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<Organization> reactivateOrganization(
        ActorContext actor,
        UUID organizationId,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        Organization updated = B.organization().reactivateOrganization(actor, organizationId, effectiveRequestId);
        return ResponseWrapper.ok("OK", updated, effectiveRequestId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<Organization> archiveOrganization(
        ActorContext actor,
        UUID organizationId,
        String requestId,
        Clock clock
    ) {
        String effectiveRequestId = effectiveRequestId(requestId);
        Organization updated = B.organization().archiveOrganization(actor, organizationId, effectiveRequestId);
        return ResponseWrapper.ok("OK", updated, effectiveRequestId, effectiveClock(clock).instant());
    }

    public InternalProblem toInternalProblem(SharedDomainException ex, String instancePath, String requestId) {
        ErrorCode code = ex.getErrorCode();
        int httpStatus = mapHttpStatus(code);
        return new InternalProblem(
            URI.create("https://internal.resourcehub/problems/" + code.name().toLowerCase().replace('_', '-')),
            code.name(),
            httpStatus,
            ex.getMessage(),
            instancePath != null ? instancePath : "/api/v1/organizations",
            code,
            effectiveRequestId(requestId),
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private static int mapHttpStatus(ErrorCode code) {
        if (code == ErrorCode.VALIDATION_FAILED || code == ErrorCode.MALFORMED_REQUEST) {
            return 400;
        }
        if (code == ErrorCode.UNAUTHENTICATED || code == ErrorCode.INVALID_CREDENTIALS) {
            return 401;
        }
        if (code == ErrorCode.SCOPE_VIOLATION || code == ErrorCode.NO_PERMISSION) {
            return 403;
        }
        if (code == ErrorCode.NOT_FOUND) {
            return 404;
        }
        if (code == ErrorCode.ALREADY_EXISTS || code == ErrorCode.TRANSITION_NOT_ALLOWED) {
            return 409;
        }
        return 500;
    }

    private static String effectiveRequestId(String requestId) {
        return (requestId == null || requestId.isBlank()) ? UUID.randomUUID().toString() : requestId;
    }

    private static Clock effectiveClock(Clock clock) {
        return clock != null ? clock : Clock.systemUTC();
    }
}
