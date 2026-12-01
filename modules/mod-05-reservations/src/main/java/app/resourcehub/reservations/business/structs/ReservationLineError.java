package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;

public record ReservationLineError(
    int lineIndex,
    ErrorCode errorCode,
    String message
) {
}
