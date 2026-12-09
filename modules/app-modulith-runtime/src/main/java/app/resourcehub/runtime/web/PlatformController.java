package app.resourcehub.runtime.web;

import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.runtime.web.RuntimePayloads.CreateOrganizationPayload;
import app.resourcehub.runtime.web.RuntimePayloads.PlatformLoginPayload;
import jakarta.servlet.http.HttpServletRequest;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class PlatformController {

    private final GatewayExecutionSupport gateway;

    public PlatformController(GatewayExecutionSupport gateway) {
        this.gateway = gateway;
    }

    @GetMapping({"/error-catalog", "/platform/error-catalog"})
    public ResponseEntity<?> getErrorCatalog(HttpServletRequest request) {
        return gateway.executePlatformPublic(
            request,
            ctx -> app.resourcehub.platform.api.A.errorCatalog().getErrorCatalog(ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(
        @RequestBody PlatformLoginPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executePlatformPublic(
            request,
            ctx -> app.resourcehub.platform.api.A.platformAuth().login(
                new PlatformLoginCommand(payload.resolvedAddress(), payload.resolvedSecret()),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/organizations")
    public ResponseEntity<?> listOrganizations(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().listOrganizations(
                ctx.actor(),
                page,
                size,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/organizations")
    public ResponseEntity<?> createOrganization(
        @RequestBody CreateOrganizationPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().createOrganization(
                ctx.actor(),
                toCreateCommand(payload),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/organizations/{orgId}")
    public ResponseEntity<?> getOrganization(
        @PathVariable UUID orgId,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().getOrganization(
                ctx.actor(),
                orgId,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/organizations/{orgId}/resume-provisioning")
    public ResponseEntity<?> resumeProvisioning(
        @PathVariable UUID orgId,
        @RequestBody(required = false) CreateOrganizationPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().resumeProvisioning(
                ctx.actor(),
                orgId,
                payload != null ? toCreateCommand(payload) : null,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/organizations/{orgId}/suspend")
    public ResponseEntity<?> suspendOrganization(
        @PathVariable UUID orgId,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().suspendOrganization(
                ctx.actor(),
                orgId,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/organizations/{orgId}/reactivate")
    public ResponseEntity<?> reactivateOrganization(
        @PathVariable UUID orgId,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().reactivateOrganization(
                ctx.actor(),
                orgId,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/organizations/{orgId}/archive")
    public ResponseEntity<?> archiveOrganization(
        @PathVariable UUID orgId,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformOrganizations().archiveOrganization(
                ctx.actor(),
                orgId,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<?> listPlatformAuditLogs(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "30") int size,
        HttpServletRequest request
    ) {
        return gateway.executePlatformAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.platformAudit().listAuditLogs(
                ctx.actor(),
                page,
                size,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    private static CreateOrganizationCommand toCreateCommand(CreateOrganizationPayload payload) {
        char[] secret = payload.initialAdminSecret() != null
            ? payload.initialAdminSecret().toCharArray()
            : new char[0];
        return new CreateOrganizationCommand(
            payload.slug(),
            payload.name(),
            payload.initialTimeZoneId(),
            payload.initialAdminAddress(),
            payload.initialAdminDisplayName(),
            secret,
            payload.dbHost(),
            payload.dbPort()
        );
    }
}
