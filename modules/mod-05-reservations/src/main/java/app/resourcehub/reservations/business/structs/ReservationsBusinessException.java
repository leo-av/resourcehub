package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.util.List;
import java.util.UUID;

public class ReservationsBusinessException extends SharedDomainException {

    private final List<ReservationLineError> lineErrors;
    private final List<ConflictingReservationItem> conflictDetails;
    private final UUID policyId;

    public ReservationsBusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, List.of(), List.of(), null);
    }

    public ReservationsBusinessException(ErrorCode errorCode, String message, UUID policyId) {
        this(errorCode, message, List.of(), List.of(), policyId);
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors
    ) {
        this(errorCode, message, lineErrors, List.of(), null);
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors,
        List<ConflictingReservationItem> conflictDetails
    ) {
        this(errorCode, message, lineErrors, conflictDetails, null);
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors,
        List<ConflictingReservationItem> conflictDetails,
        UUID policyId
    ) {
        super(errorCode, message);
        this.lineErrors = lineErrors == null ? List.of() : List.copyOf(lineErrors);
        this.conflictDetails = conflictDetails == null ? List.of() : List.copyOf(conflictDetails);
        this.policyId = policyId;
    }

    public List<ReservationLineError> getLineErrors() {
        return lineErrors;
    }

    public List<ConflictingReservationItem> getConflictDetails() {
        return conflictDetails;
    }

    public UUID getPolicyId() {
        return policyId;
    }
}
