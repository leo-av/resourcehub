package app.resourcehub.runtime.web;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.LogoutCommand;
import app.resourcehub.access.business.structs.PatchConsoleUserCommand;
import app.resourcehub.access.business.structs.RefreshTokenCommand;
import app.resourcehub.availability.business.structs.CreateCalendarExceptionCommand;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.platform.business.structs.UpdateOrganizationSettingsCommand;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.PreviewTemporalBlockCommand;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.PatchResourceCommand;
import app.resourcehub.resources.business.structs.PatchResourceStatusCommand;
import app.resourcehub.runtime.web.RuntimePayloads.ApprovalDecisionPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateCalendarExceptionPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateConsoleUserPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateReservationPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateResourcePayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateResourceTypePayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateTemporalBlockPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LocalAuthPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LogoutPayload;
import app.resourcehub.runtime.web.RuntimePayloads.ModifyReservationPayload;
import app.resourcehub.runtime.web.RuntimePayloads.PatchConsoleUserPayload;
import app.resourcehub.runtime.web.RuntimePayloads.PatchResourcePayload;
import app.resourcehub.runtime.web.RuntimePayloads.PatchResourceStatusPayload;
import app.resourcehub.runtime.web.RuntimePayloads.PreviewTemporalBlockPayload;
import app.resourcehub.runtime.web.RuntimePayloads.RefreshTokenPayload;
import app.resourcehub.runtime.web.RuntimePayloads.UpdateOrgSettingsPayload;
import app.resourcehub.runtime.web.RuntimePayloads.WeeklyScheduleEntryPayload;
import app.resourcehub.shared.business.structs.ResourceNature;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/console")
public class ConsoleChannelController {

    private final GatewayExecutionSupport gateway;

    public ConsoleChannelController(GatewayExecutionSupport gateway) {
        this.gateway = gateway;
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(
        @RequestBody LocalAuthPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantPublic(
            request,
            ctx -> app.resourcehub.access.api.A.consoleAuth().login(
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
            ctx -> app.resourcehub.access.api.A.consoleAuth().refresh(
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
            ctx -> app.resourcehub.access.api.A.consoleAuth().logout(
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
            ctx -> app.resourcehub.access.api.A.consoleAuth().me(ctx.bearerToken(), ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/users")
    public ResponseEntity<?> listUsers(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "30") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.consoleUsers()
                .listUsers(ctx.actor(), page, size, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/users")
    public ResponseEntity<?> createUser(
        @RequestBody CreateConsoleUserPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.consoleUsers().createUser(
                ctx.actor(),
                new CreateConsoleUserCommand(
                    payload.role(),
                    payload.email(),
                    payload.fullName(),
                    payload.phone(),
                    payload.rawPassword() != null ? payload.rawPassword().toCharArray() : null,
                    payload.linkedPersonResourceId()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/users/{userId}")
    public ResponseEntity<?> getUser(
        @PathVariable UUID userId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.consoleUsers()
                .getUser(ctx.actor(), userId, ctx.requestId(), ctx.clock())
        );
    }

    @PatchMapping("/users/{userId}")
    public ResponseEntity<?> patchUser(
        @PathVariable UUID userId,
        @RequestBody PatchConsoleUserPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.access.api.A.consoleUsers().patchUser(
                ctx.actor(),
                userId,
                new PatchConsoleUserCommand(
                    payload.role(),
                    payload.status(),
                    payload.linkedPersonResourceId(),
                    Boolean.TRUE.equals(payload.clearPersonLink())
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/resource-types")
    public ResponseEntity<?> listResourceTypes(
        @RequestParam(required = false) ResourceNature nature,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> nature != null
                ? app.resourcehub.resources.api.A.consoleCatalog()
                    .listResourceTypes(ctx.actor(), nature, ctx.requestId(), ctx.clock())
                : app.resourcehub.resources.api.A.consoleCatalog()
                    .listResourceTypes(ctx.actor(), ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/resource-types")
    public ResponseEntity<?> createResourceType(
        @RequestBody CreateResourceTypePayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
                ctx.actor(),
                new CreateResourceTypeCommand(
                    payload.code(),
                    payload.name(),
                    payload.description(),
                    payload.nature()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/resources")
    public ResponseEntity<?> listResources(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "50") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog()
                .listResources(ctx.actor(), page, size, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/resources")
    public ResponseEntity<?> createResource(
        @RequestBody CreateResourcePayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog().createResource(
                ctx.actor(),
                new CreateResourceCommand(
                    payload.resourceTypeId(),
                    payload.code(),
                    payload.name(),
                    payload.description(),
                    payload.capacity() != null ? payload.capacity() : 1,
                    Boolean.TRUE.equals(payload.requiresApproval()),
                    Boolean.TRUE.equals(payload.allowProfessionalApproval()),
                    payload.linkedUserId(),
                    payload.parentId()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PatchMapping("/resources/{resourceId}")
    public ResponseEntity<?> patchResource(
        @PathVariable UUID resourceId,
        @RequestBody PatchResourcePayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog().patchResource(
                ctx.actor(),
                resourceId,
                new PatchResourceCommand(
                    payload.capacity(),
                    payload.status(),
                    payload.parentId(),
                    payload.clearParent()
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PatchMapping("/resources/{resourceId}/status")
    public ResponseEntity<?> patchResourceStatus(
        @PathVariable UUID resourceId,
        @RequestBody PatchResourceStatusPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog().patchResourceStatus(
                ctx.actor(),
                resourceId,
                new PatchResourceStatusCommand(payload.status()),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/resources/{resourceId}/hierarchy")
    public ResponseEntity<?> getHierarchyFamily(
        @PathVariable UUID resourceId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.consoleCatalog()
                .getHierarchyFamily(ctx.actor(), resourceId, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/resources/{resourceId}/availability")
    public ResponseEntity<?> getAvailability(
        @PathVariable UUID resourceId,
        @RequestParam Instant startAt,
        @RequestParam Instant endAt,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations().getEffectiveAvailability(
                ctx.actor(),
                resourceId,
                startAt,
                endAt,
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/resources/{resourceId}/schedules")
    public ResponseEntity<?> listWeeklySchedules(
        @PathVariable UUID resourceId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.availability.api.A.consoleAvailability()
                .listWeeklySchedules(ctx.actor(), resourceId, ctx.requestId(), ctx.clock())
        );
    }

    @PutMapping("/resources/{resourceId}/schedules")
    public ResponseEntity<?> replaceWeeklySchedules(
        @PathVariable UUID resourceId,
        @RequestBody List<WeeklyScheduleEntryPayload> entries,
        HttpServletRequest request
    ) {
        List<WeeklyScheduleEntry> mapped = entries == null
            ? List.of()
            : entries.stream()
                .map(e -> new WeeklyScheduleEntry(
                    e.dayOfWeek() != null ? e.dayOfWeek() : 0,
                    e.startLocalTime(),
                    e.endLocalTime(),
                    e.validFrom(),
                    e.validUntil()
                ))
                .toList();
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.availability.api.A.consoleAvailability()
                .replaceWeeklySchedule(ctx.actor(), resourceId, mapped, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/resources/{resourceId}/exceptions")
    public ResponseEntity<?> listExceptions(
        @PathVariable UUID resourceId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.availability.api.A.consoleAvailability()
                .listExceptions(ctx.actor(), resourceId, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/resources/{resourceId}/exceptions")
    public ResponseEntity<?> createException(
        @PathVariable UUID resourceId,
        @RequestBody CreateCalendarExceptionPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.availability.api.A.consoleAvailability().createException(
                ctx.actor(),
                resourceId,
                new CreateCalendarExceptionCommand(
                    payload.exceptionDate(),
                    payload.type(),
                    payload.startLocalTime(),
                    payload.endLocalTime(),
                    payload.reason()
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/resources/{resourceId}/blocks/preview")
    public ResponseEntity<?> previewBlockConflicts(
        @PathVariable UUID resourceId,
        @RequestBody PreviewTemporalBlockPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().previewBlockConflicts(
                ctx.actor(),
                resourceId,
                new PreviewTemporalBlockCommand(payload.startAt(), payload.endAt()),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/resources/{resourceId}/blocks")
    public ResponseEntity<?> createManualBlock(
        @PathVariable UUID resourceId,
        @RequestBody CreateTemporalBlockPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().createManualBlock(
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

    @PostMapping("/blocks/{blockId}/release")
    public ResponseEntity<?> releaseBlock(
        @PathVariable UUID blockId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations()
                .releaseBlock(ctx.actor(), blockId, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/reservations")
    public ResponseEntity<?> listReservations(
        @RequestParam(required = false) UUID holderUserId,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "30") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations()
                .listReservations(ctx.actor(), holderUserId, page, size, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/reservations")
    public ResponseEntity<?> createReservation(
        @RequestBody CreateReservationPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().createReservation(
                ctx.actor(),
                new CreateReservationCommand(
                    payload.resourceId(),
                    payload.startAt(),
                    payload.endAt(),
                    payload.requestedUnits(),
                    payload.requestedHolderId(),
                    AppChannelController.mapLines(payload.lines())
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PutMapping("/reservations/{reservationId}")
    public ResponseEntity<?> modifyReservation(
        @PathVariable UUID reservationId,
        @RequestBody ModifyReservationPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().modifyReservation(
                ctx.actor(),
                reservationId,
                new ModifyReservationCommand(
                    payload.resourceId(),
                    payload.startAt(),
                    payload.endAt(),
                    payload.requestedUnits(),
                    AppChannelController.mapLines(payload.lines())
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/reservations/{reservationId}/cancel")
    public ResponseEntity<?> cancelReservation(
        @PathVariable UUID reservationId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.consoleReservations()
                .cancelReservation(ctx.actor(), reservationId, ctx.requestId(), ctx.clock())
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
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().approveReservation(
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
            ctx -> app.resourcehub.reservations.api.A.consoleReservations().rejectReservation(
                ctx.actor(),
                reservationId,
                new RejectReservationCommand(payload != null ? payload.reason() : null),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/audit-logs")
    public ResponseEntity<?> listAuditLogs(
        @RequestParam(required = false) UUID actorId,
        @RequestParam(required = false) String operationCode,
        @RequestParam(required = false) String outcome,
        @RequestParam(required = false) String correlationId,
        @RequestParam(required = false) Instant fromOccurredAt,
        @RequestParam(required = false) Instant toOccurredAt,
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "30") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.traceability.api.A.consoleAudit().listAuditLogs(
                ctx.actor(),
                actorId,
                operationCode,
                outcome,
                correlationId,
                fromOccurredAt,
                toOccurredAt,
                page,
                size,
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/organization/settings")
    public ResponseEntity<?> getOrganizationSettings(HttpServletRequest request) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.consoleOrgSettings()
                .getSettings(ctx.actor(), ctx.organizationId(), ctx.requestId(), ctx.clock())
        );
    }

    @PutMapping("/organization/settings")
    public ResponseEntity<?> updateOrganizationSettings(
        @RequestBody UpdateOrgSettingsPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.platform.api.A.consoleOrgSettings().updateSettings(
                ctx.actor(),
                ctx.organizationId(),
                new UpdateOrganizationSettingsCommand(
                    payload.timeZoneId(),
                    payload.defaultCurrencyCode(),
                    payload.maxResourceDepth() != null ? payload.maxResourceDepth() : (short) 3,
                    payload.seriesMaxHorizonDays() != null ? payload.seriesMaxHorizonDays() : 365,
                    payload.seriesMaxOccurrences() != null ? payload.seriesMaxOccurrences() : 52,
                    payload.waitlistMaxEntries() != null ? payload.waitlistMaxEntries() : 50,
                    payload.waitlistOfferWindowMinutes() != null ? payload.waitlistOfferWindowMinutes() : 15,
                    payload.approvalExpirationWindowHours() != null ? payload.approvalExpirationWindowHours() : 24,
                    payload.attendanceAutoCompleteWindowHours() != null
                        ? payload.attendanceAutoCompleteWindowHours()
                        : 24,
                    Boolean.TRUE.equals(payload.allowStandardUserSpaceBooking())
                ),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }
}
