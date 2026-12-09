package app.resourcehub.runtime.web;

import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.LogoutCommand;
import app.resourcehub.access.business.structs.RefreshTokenCommand;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.CancelProfessionalSessionCommand;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.runtime.web.RuntimePayloads.ApprovalDecisionPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CancelSessionPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateTemporalBlockPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LocalAuthPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LogoutPayload;
import app.resourcehub.runtime.web.RuntimePayloads.RefreshTokenPayload;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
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
@RequestMapping("/api/v1/workspace")
public class WorkspaceChannelController {

    private final GatewayExecutionSupport gateway;

    public WorkspaceChannelController(GatewayExecutionSupport gateway) {
        this.gateway = gateway;
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(
        @RequestBody LocalAuthPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantPublic(
            request,
            ctx -> app.resourcehub.access.api.A.workspaceAuth().login(
                new LocalAuthCommand(
                    payload.organizationId() != null ? payload.organizationId() : ctx.organizationId(),
                    payload.email(),
                    payload.password() != null ? payload.password().toCharArray() : new char[0]
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/auth/refresh")
    public ResponseEntity<?> refresh(
        @RequestBody RefreshTokenPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantPublic(
            request,
            ctx -> app.resourcehub.access.api.A.workspaceAuth().refresh(
                new RefreshTokenCommand(
                    payload.organizationId() != null ? payload.organizationId() : ctx.organizationId(),
                    payload.refreshToken()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/auth/logout")
    public ResponseEntity<?> logout(
        @RequestBody(required = false) LogoutPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.workspaceAuth().logout(
                new LogoutCommand(
                    payload != null && payload.accessToken() != null ? payload.accessToken() : ctx.bearerToken(),
                    payload != null ? payload.refreshToken() : null
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/auth/me")
    public ResponseEntity<?> me(HttpServletRequest request) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.workspaceAuth().me(ctx.bearerToken(), ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/agenda")
    public ResponseEntity<?> getAgenda(
        @RequestParam(required = false) Instant from,
        @RequestParam(required = false) Instant to,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.workspaceAgenda()
                .getAgenda(ctx.actor(), from, to, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/sessions/cancel")
    public ResponseEntity<?> cancelSession(
        @RequestBody CancelSessionPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.workspaceAgenda().cancelSession(
                ctx.actor(),
                new CancelProfessionalSessionCommand(
                    payload.resourceId(),
                    payload.sessionStartAt(),
                    payload.sessionEndAt(),
                    payload.reason()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/resources/{resourceId}/blocks")
    public ResponseEntity<?> createSelfBlock(
        @PathVariable UUID resourceId,
        @RequestBody CreateTemporalBlockPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.availability.api.A.consoleAvailability().registerWorkspaceSelfBlock(
                ctx.actor(),
                resourceId,
                new CreateTemporalBlockCommand(
                    payload.origin(),
                    payload.startAt(),
                    payload.endAt(),
                    Boolean.TRUE.equals(payload.forcedConfirmation()),
                    payload.externalCalendarEventId(),
                    payload.reason()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/reservations/{reservationId}/approve")
    public ResponseEntity<?> approveReservation(
        @PathVariable UUID reservationId,
        @RequestBody(required = false) ApprovalDecisionPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.workspaceAgenda().approveReservation(
                ctx.actor(),
                reservationId,
                new ApproveReservationCommand(payload != null ? payload.reason() : null),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/reservations/{reservationId}/reject")
    public ResponseEntity<?> rejectReservation(
        @PathVariable UUID reservationId,
        @RequestBody(required = false) ApprovalDecisionPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.workspaceAgenda().rejectReservation(
                ctx.actor(),
                reservationId,
                new RejectReservationCommand(payload != null ? payload.reason() : null),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }
}
