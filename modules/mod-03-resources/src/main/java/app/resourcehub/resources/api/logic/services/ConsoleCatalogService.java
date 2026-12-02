package app.resourcehub.resources.api.logic.services;

import app.resourcehub.access.business.logic.instance.AuthorizationBusiness;
import app.resourcehub.access.business.structs.AccessBusinessException;
import app.resourcehub.resources.business.B;
import app.resourcehub.resources.business.structs.CatalogPage;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.PatchResourceCommand;
import app.resourcehub.resources.business.structs.PatchResourceStatusCommand;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.resources.business.structs.ResourcesBusinessException;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.ResourceNature;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public class ConsoleCatalogService {

    private static final AuthorizationBusiness DEFAULT_AUTHZ = new AuthorizationBusiness();

    public ResponseWrapper<ResourceType> createResourceType(
        ActorContext actor,
        CreateResourceTypeCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        if (command == null) {
            throw new ResourcesBusinessException(ErrorCode.VALIDATION_FAILED, "Request body must not be null");
        }
        ResourceType created = B.resourceTypes().createResourceType(
            command.code(),
            command.name(),
            command.description(),
            command.nature()
        );
        return ResponseWrapper.ok("OK", created, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<List<ResourceType>> listResourceTypes(
        ActorContext actor,
        String requestId,
        Clock clock
    ) {
        return listResourceTypes(actor, null, requestId, clock);
    }

    public ResponseWrapper<List<ResourceType>> listResourceTypes(
        ActorContext actor,
        ResourceNature nature,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        List<ResourceType> items = nature == null
            ? B.resourceTypes().listResourceTypes()
            : B.resourceTypes().listResourceTypesByNature(nature);
        return ResponseWrapper.ok("OK", items, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<CatalogResource> createResource(
        ActorContext actor,
        CreateResourceCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        if (command == null) {
            throw new ResourcesBusinessException(ErrorCode.VALIDATION_FAILED, "Request body must not be null");
        }
        CatalogResource created = B.resources().createResource(
            command.resourceTypeId(),
            command.code(),
            command.name(),
            command.description(),
            command.capacity(),
            command.requiresApproval(),
            command.allowProfessionalApproval(),
            command.linkedUserId(),
            command.parentId()
        );
        return ResponseWrapper.ok("OK", created, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<CatalogResource> patchResourceStatus(
        ActorContext actor,
        UUID resourceId,
        PatchResourceStatusCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        if (command == null) {
            throw new ResourcesBusinessException(ErrorCode.VALIDATION_FAILED, "Request body must not be null");
        }
        CatalogResource updated = B.resources().transitionStatus(resourceId, command.status());
        return ResponseWrapper.ok("OK", updated, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<CatalogResource> patchResource(
        ActorContext actor,
        UUID resourceId,
        PatchResourceCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        boolean hasParentUpdate = command != null
            && (Boolean.TRUE.equals(command.clearParent()) || command.parentId() != null);
        if (command == null || (command.capacity() == null && command.status() == null && !hasParentUpdate)) {
            throw new ResourcesBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "PatchResourceCommand must specify capacity, status or hierarchy change"
            );
        }
        CatalogResource updated = null;
        if (hasParentUpdate) {
            UUID targetParent = Boolean.TRUE.equals(command.clearParent()) ? null : command.parentId();
            updated = B.resources().updateParent(resourceId, targetParent);
        }
        if (command.capacity() != null) {
            updated = B.resources().updateCapacity(resourceId, command.capacity());
        }
        if (command.status() != null) {
            updated = B.resources().transitionStatus(resourceId, command.status());
        }
        return ResponseWrapper.ok("OK", updated, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<ResourceHierarchyFamily> getHierarchyFamily(
        ActorContext actor,
        UUID resourceId,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        ResourceHierarchyFamily family = B.resources().getHierarchyFamily(resourceId);
        return ResponseWrapper.ok("OK", family, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<PageResponse<CatalogResource>> listResources(
        ActorContext actor,
        int page,
        int size,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        CatalogPage result = B.resources().listPage(page, size);
        PageResponse<CatalogResource> payload = new PageResponse<>(
            result.items(),
            result.page(),
            result.size(),
            result.totalItems(),
            result.totalPages()
        );
        return ResponseWrapper.ok("OK", payload, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public InternalProblem toInternalProblem(ResourcesBusinessException ex, String instancePath, String requestId) {
        ErrorCode code = ex.getErrorCode();
        int httpStatus = mapHttpStatus(code);
        return new InternalProblem(
            URI.create("https://internal.resourcehub/problems/" + code.name().toLowerCase().replace('_', '-')),
            code.name(),
            httpStatus,
            ex.getMessage(),
            instancePath != null ? instancePath : "/api/v1/console/resources",
            code,
            effectiveRequestId(requestId),
            null,
            List.of(),
            List.of(),
            List.of()
        );
    }

    private static void requireConsoleManagement(ActorContext actor) {
        AuthorizationBusiness authz = app.resourcehub.access.business.B.isInitialized()
            ? app.resourcehub.access.business.B.authorization()
            : DEFAULT_AUTHZ;
        try {
            authz.assertConsoleOperation(actor, false);
        } catch (AccessBusinessException ex) {
            throw new ResourcesBusinessException(ex.getErrorCode(), ex.getMessage());
        }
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
        if (code == ErrorCode.ALREADY_EXISTS
            || code == ErrorCode.TRANSITION_NOT_ALLOWED
            || code == ErrorCode.BOOKING_CAPACITY_EXCEEDED) {
            return 409;
        }
        if (code == ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE
            || code == ErrorCode.CATALOG_HIERARCHY_DEPTH_EXCEEDED
            || code == ErrorCode.CATALOG_HIERARCHY_CYCLE_DETECTED) {
            return 422;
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
