package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.util.List;

public class ReservationsBusinessException extends SharedDomainException {

    private final List<ReservationLineError> lineErrors;

    public ReservationsBusinessException(ErrorCode errorCode, String message) {
        this(errorCode, message, List.of());
    }

    public ReservationsBusinessException(
        ErrorCode errorCode,
        String message,
        List<ReservationLineError> lineErrors
    ) {
        super(errorCode, message);
        this.lineErrors = lineErrors == null ? List.of() : List.copyOf(lineErrors);
    }

    public List<ReservationLineError> getLineErrors() {
        return lineErrors;
    }
}
