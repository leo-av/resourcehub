package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.util.List;

public class ReservationsBusinessException extends SharedDomainException {

    private final List<ReservationLineError> lineErrors;
    private final List<ConflictingReservationItem> conflictDetails;

    public ReservationsBusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, List.of(), List.of());
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors
    ) {
        this(errorCode, message, lineErrors, List.of());
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors,
        List<ConflictingReservationItem> conflictDetails
    ) {
        super(errorCode, message);
        this.lineErrors = lineErrors == null ? List.of() : List.copyOf(lineErrors);
        this.conflictDetails = conflictDetails == null ? List.of() : List.copyOf(conflictDetails);
    }

    public List<ReservationLineError> getLineErrors() {
        return lineErrors;
    }

    public List<ConflictingReservationItem> getConflictDetails() {
        return conflictDetails;
    }
}
