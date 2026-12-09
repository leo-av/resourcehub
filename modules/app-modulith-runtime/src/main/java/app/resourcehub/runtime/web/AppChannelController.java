package app.resourcehub.runtime.web;

import app.resourcehub.access.business.structs.LocalAuthCommand;
import app.resourcehub.access.business.structs.LogoutCommand;
import app.resourcehub.access.business.structs.RefreshTokenCommand;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.runtime.web.RuntimePayloads.CreateRecurringSeriesPayload;
import app.resourcehub.runtime.web.RuntimePayloads.CreateReservationPayload;
import app.resourcehub.runtime.web.RuntimePayloads.JoinWaitlistPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LocalAuthPayload;
import app.resourcehub.runtime.web.RuntimePayloads.LogoutPayload;
import app.resourcehub.runtime.web.RuntimePayloads.ModifyRecurringSeriesPayload;
import app.resourcehub.runtime.web.RuntimePayloads.ModifyReservationPayload;
import app.resourcehub.runtime.web.RuntimePayloads.RefreshTokenPayload;
import app.resourcehub.runtime.web.RuntimePayloads.ReservationLinePayload;
import app.resourcehub.shared.business.structs.ResourceNature;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/app")
public class AppChannelController {

    private final GatewayExecutionSupport gateway;

    public AppChannelController(GatewayExecutionSupport gateway) {
        this.gateway = gateway;
    }

    @PostMapping("/auth/login")
    public ResponseEntity<?> login(
        @RequestBody LocalAuthPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantPublic(
            request,
            ctx -> app.resourcehub.access.api.A.appAuth().login(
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
            ctx -> app.resourcehub.access.api.A.appAuth().refresh(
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
            ctx -> app.resourcehub.access.api.A.appAuth().logout(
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
            ctx -> app.resourcehub.access.api.A.appAuth().me(ctx.bearerToken(), ctx.requestId(), ctx.clock())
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
                ? app.resourcehub.resources.api.A.appCatalog()
                    .listResourceTypes(ctx.actor(), nature, ctx.requestId(), ctx.clock())
                : app.resourcehub.resources.api.A.appCatalog()
                    .listResourceTypes(ctx.actor(), ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/resources")
    public ResponseEntity<?> listResources(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.resources.api.A.appCatalog()
                .listResources(ctx.actor(), page, size, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/resources/{resourceId}/availability")
    public ResponseEntity<?> getEffectiveAvailability(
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

    @PostMapping("/reservations")
    public ResponseEntity<?> createReservation(
        @RequestBody CreateReservationPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations().createReservation(
                ctx.actor(),
                new CreateReservationCommand(
                    payload.resourceId(),
                    payload.startAt(),
                    payload.endAt(),
                    payload.requestedUnits(),
                    payload.requestedHolderId(),
                    mapLines(payload.lines())
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/reservations")
    public ResponseEntity<?> listOwnReservations(
        @RequestParam(defaultValue = "1") int page,
        @RequestParam(defaultValue = "20") int size,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .listOwnReservations(ctx.actor(), page, size, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/reservations/{reservationId}")
    public ResponseEntity<?> getOwnReservation(
        @PathVariable UUID reservationId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .getOwnReservation(ctx.actor(), reservationId, ctx.requestId(), ctx.clock())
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
            ctx -> app.resourcehub.reservations.api.A.appReservations().modifyReservation(
                ctx.actor(),
                reservationId,
                new ModifyReservationCommand(
                    payload.resourceId(),
                    payload.startAt(),
                    payload.endAt(),
                    payload.requestedUnits(),
                    mapLines(payload.lines())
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
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .cancelReservation(ctx.actor(), reservationId, ctx.requestId(), ctx.clock())
        );
    }

    @GetMapping("/reservations/{reservationId}/history")
    public ResponseEntity<?> getReservationHistory(
        @PathVariable UUID reservationId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.traceability.api.A.appHistory()
                .getReservationHistory(ctx.actor(), reservationId, ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/series")
    public ResponseEntity<?> createRecurringSeries(
        @RequestBody CreateRecurringSeriesPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations().createRecurringSeries(
                ctx.actor(),
                new CreateRecurringSeriesCommand(
                    payload.resourceId(),
                    payload.requestedUnits(),
                    payload.requestedHolderId(),
                    payload.frequency(),
                    payload.daysOfWeek(),
                    payload.conflictPolicy(),
                    payload.localStartTime(),
                    payload.durationMinutes() != null ? payload.durationMinutes() : 60,
                    payload.seriesStartDate(),
                    payload.seriesEndDate(),
                    payload.occurrenceCount()
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PutMapping("/series/{seriesId}")
    public ResponseEntity<?> modifyRecurringSeries(
        @PathVariable UUID seriesId,
        @RequestBody ModifyRecurringSeriesPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations().modifyRecurringSeries(
                ctx.actor(),
                seriesId,
                new ModifyRecurringSeriesCommand(
                    payload.scope(),
                    payload.targetReservationId(),
                    Boolean.TRUE.equals(payload.cancel()),
                    payload.newLocalStartTime(),
                    payload.newDurationMinutes(),
                    payload.newRequestedUnits(),
                    payload.conflictPolicy()
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @PostMapping("/waitlist")
    public ResponseEntity<?> joinWaitlist(
        @RequestBody JoinWaitlistPayload payload,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations().joinWaitlist(
                ctx.actor(),
                new JoinWaitlistCommand(
                    payload.resourceId(),
                    payload.startAt(),
                    payload.endAt(),
                    payload.requestedUnits(),
                    payload.promotionMode(),
                    payload.requestedHolderId()
                ),
                ctx.organizationContext(),
                ctx.requestId(),
                ctx.clock()
            )
        );
    }

    @GetMapping("/waitlist")
    public ResponseEntity<?> listOwnWaitlist(HttpServletRequest request) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .listOwnWaitlist(ctx.actor(), ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/waitlist/{entryId}/accept")
    public ResponseEntity<?> acceptWaitlistOffer(
        @PathVariable UUID entryId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .acceptWaitlistOffer(ctx.actor(), entryId, ctx.organizationContext(), ctx.requestId(), ctx.clock())
        );
    }

    @PostMapping("/waitlist/{entryId}/cancel")
    public ResponseEntity<?> cancelWaitlistEntry(
        @PathVariable UUID entryId,
        HttpServletRequest request
    ) {
        return gateway.executeTenantAuthenticated(
            request,
            ctx -> app.resourcehub.reservations.api.A.appReservations()
                .cancelWaitlistEntry(ctx.actor(), entryId, ctx.organizationContext(), ctx.requestId(), ctx.clock())
        );
    }

    static List<ReservationLineRequest> mapLines(List<ReservationLinePayload> lines) {
        if (lines == null) {
            return null;
        }
        return lines.stream()
            .map(l -> new ReservationLineRequest(l.resourceId(), l.startAt(), l.endAt(), l.requestedUnits()))
            .toList();
    }
}
