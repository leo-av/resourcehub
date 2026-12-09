package app.resourcehub.reservations.api.logic.services;

import app.resourcehub.access.business.logic.instance.AuthorizationBusiness;
import app.resourcehub.access.business.structs.AccessBusinessException;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.TemporalBlock;
import app.resourcehub.reservations.business.B;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.BackOfficeReservation;
import app.resourcehub.reservations.business.structs.BackOfficeReservationPage;
import app.resourcehub.reservations.business.structs.BlockConflictPreview;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ForcedManualBlockResult;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.PreviewTemporalBlockCommand;
import app.resourcehub.reservations.business.structs.RecurringSeriesResult;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.shared.api.structs.ErrorDetail;
import app.resourcehub.shared.api.structs.InternalProblem;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public class ConsoleReservationService {

    private static final AuthorizationBusiness DEFAULT_AUTHZ = new AuthorizationBusiness();

    public ResponseWrapper<Reservation> createReservation(
        ActorContext actor,
        CreateReservationCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        Reservation created = B.reservations().createAssistedReservation(actor, command, orgContext, correlationId);
        return ResponseWrapper.ok("OK", created, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<PageResponse<BackOfficeReservation>> listReservations(
        ActorContext actor,
        UUID holderUserId,
        int page,
        int size,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        BackOfficeReservationPage result = B.reservations().listConsoleReservations(actor, holderUserId, page, size);
        PageResponse<BackOfficeReservation> payload = new PageResponse<>(
            result.items(),
            result.page(),
            result.size(),
            result.totalItems(),
            result.totalPages()
        );
        return ResponseWrapper.ok("OK", payload, effectiveRequestId(requestId), effectiveClock(clock).instant());
    }

    public ResponseWrapper<Reservation> modifyReservation(
        ActorContext actor,
        UUID reservationId,
        ModifyReservationCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        Reservation modified = B.reservations().modifyReservation(
            actor, reservationId, command, orgContext, correlationId
        );
        return ResponseWrapper.ok("OK", modified, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<Reservation> cancelReservation(
        ActorContext actor,
        UUID reservationId,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        Reservation cancelled = B.reservations().cancelReservation(actor, reservationId, correlationId);
        return ResponseWrapper.ok("OK", cancelled, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<RecurringSeriesResult> createRecurringSeries(
        ActorContext actor,
        CreateRecurringSeriesCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        RecurringSeriesResult created = B.series().createRecurringSeries(actor, command, orgContext, correlationId);
        return ResponseWrapper.ok("OK", created, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<RecurringSeriesResult> modifyRecurringSeries(
        ActorContext actor,
        UUID seriesId,
        ModifyRecurringSeriesCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        RecurringSeriesResult updated = B.series().modifyRecurringSeries(
            actor, seriesId, command, orgContext, correlationId
        );
        return ResponseWrapper.ok("OK", updated, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<WaitlistEntry> joinWaitlist(
        ActorContext actor,
        JoinWaitlistCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        WaitlistEntry entry = B.waitlist().joinWaitlist(actor, command, orgContext, correlationId);
        return ResponseWrapper.ok("OK", entry, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<WaitlistEntry> cancelWaitlistEntry(
        ActorContext actor,
        UUID entryId,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        WaitlistEntry cancelled = B.waitlist().cancelWaitlistEntry(actor, entryId, orgContext, correlationId);
        return ResponseWrapper.ok("OK", cancelled, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<List<WaitlistEntry>> listResourceWaitlist(
        ActorContext actor,
        UUID resourceId,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        List<WaitlistEntry> entries = B.waitlist().listResourceWaitlist(actor, resourceId);
        return ResponseWrapper.ok("OK", entries, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<BlockConflictPreview> previewBlockConflicts(
        ActorContext actor,
        UUID resourceId,
        PreviewTemporalBlockCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        if (command == null) {
            throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "Request body must not be null");
        }
        BlockConflictPreview preview = B.blockOrchestrator().previewBlockConflicts(
            actor,
            resourceId,
            command.startAt(),
            command.endAt(),
            correlationId
        );
        return ResponseWrapper.ok("OK", preview, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<ForcedManualBlockResult> createManualBlock(
        ActorContext actor,
        UUID resourceId,
        CreateTemporalBlockCommand command,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        if (command == null) {
            throw new ReservationsBusinessException(ErrorCode.VALIDATION_FAILED, "Request body must not be null");
        }
        ForcedManualBlockResult result = B.blockOrchestrator().executeManualBlock(
            actor,
            resourceId,
            command,
            correlationId
        );
        return ResponseWrapper.ok("OK", result, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<TemporalBlock> releaseBlock(
        ActorContext actor,
        UUID blockId,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        try {
            TemporalBlock released = app.resourcehub.availability.business.B.rules().releaseBlock(blockId);
            return ResponseWrapper.ok("OK", released, correlationId, effectiveClock(clock).instant());
        } catch (app.resourcehub.availability.business.structs.AvailabilityBusinessException ex) {
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    public ResponseWrapper<Reservation> approveReservation(
        ActorContext actor,
        UUID reservationId,
        ApproveReservationCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        Reservation approved = B.approvals().approve(actor, reservationId, command, orgContext, correlationId);
        return ResponseWrapper.ok("OK", approved, correlationId, effectiveClock(clock).instant());
    }

    public ResponseWrapper<Reservation> rejectReservation(
        ActorContext actor,
        UUID reservationId,
        RejectReservationCommand command,
        OrganizationContext orgContext,
        String requestId,
        Clock clock
    ) {
        requireConsoleManagement(actor);
        String correlationId = effectiveRequestId(requestId);
        Reservation rejected = B.approvals().reject(actor, reservationId, command, orgContext, correlationId);
        return ResponseWrapper.ok("OK", rejected, correlationId, effectiveClock(clock).instant());
    }

    public InternalProblem toInternalProblem(SharedDomainException ex, String instancePath, String requestId) {
        ErrorCode code = ex.getErrorCode();
        int httpStatus = mapHttpStatus(code);
        List<ErrorDetail> details = List.of();
        if (ex instanceof ReservationsBusinessException resEx) {
            if (!resEx.getConflictDetails().isEmpty()) {
                details = new java.util.ArrayList<>(resEx.getConflictDetails().size());
                for (int i = 0; i < resEx.getConflictDetails().size(); i++) {
                    var c = resEx.getConflictDetails().get(i);
                    details.add(new ErrorDetail(
                        "conflictingReservations[" + i + "]",
                        "reservationId=" + c.reservationId()
                            + ",resourceId=" + c.resourceId()
                            + ",startAt=" + c.startAt()
                            + ",endAt=" + c.endAt()
                            + ",status=" + c.status()
                    ));
                }
            } else if (!resEx.getLineErrors().isEmpty()) {
                details = resEx.getLineErrors().stream()
                    .map(err -> new ErrorDetail(
                        "lines[" + err.lineIndex() + "]",
                        err.message()
                    ))
                    .toList();
            }
        }
        UUID policyId = ex instanceof ReservationsBusinessException resEx ? resEx.getPolicyId() : null;
        return new InternalProblem(
            URI.create("https://internal.resourcehub/problems/" + code.name().toLowerCase().replace('_', '-')),
            code.name(),
            httpStatus,
            ex.getMessage(),
            instancePath != null ? instancePath : "/api/v1/console/reservations",
            code,
            effectiveRequestId(requestId),
            policyId,
            List.of(),
            details,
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
            throw new ReservationsBusinessException(ex.getErrorCode(), ex.getMessage());
        }
    }

    private static int mapHttpStatus(ErrorCode code) {
        if (code == ErrorCode.VALIDATION_FAILED || code == ErrorCode.MALFORMED_REQUEST) {
            return 400;
        }
        if (code == ErrorCode.UNAUTHENTICATED) {
            return 401;
        }
        if (code == ErrorCode.SCOPE_VIOLATION || code == ErrorCode.NO_PERMISSION) {
            return 403;
        }
        if (code == ErrorCode.NOT_FOUND) {
            return 404;
        }
        if (code == ErrorCode.BOOKING_CONFLICT
            || code == ErrorCode.BOOKING_CAPACITY_EXCEEDED
            || code == ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT
            || code == ErrorCode.ALREADY_EXISTS
            || code == ErrorCode.TRANSITION_NOT_ALLOWED) {
            return 409;
        }
        if (code == ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE
            || code == ErrorCode.AVAILABILITY_INVALID_INTERVAL
            || code == ErrorCode.AVAILABILITY_OUTSIDE_HOURS
            || code == ErrorCode.AVAILABILITY_RESOURCE_BLOCKED
            || code == ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED
            || code == ErrorCode.BOOKING_WAITLIST_FULL
            || code == ErrorCode.BOOKING_WAITLIST_SLOT_AVAILABLE
            || code == ErrorCode.POLICY_WINDOW_VIOLATED
            || code == ErrorCode.POLICY_QUOTA_EXCEEDED
            || code == ErrorCode.POLICY_CANCELLATION_WINDOW_EXPIRED
            || code == ErrorCode.POLICY_PENALTY_ACTIVE) {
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
