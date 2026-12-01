package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record CancelProfessionalSessionCommand(
    UUID resourceId,
    Instant sessionStartAt,
    Instant sessionEndAt,
    String reason
) {
}
