package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record CreateReservationCommand(
    UUID resourceId,
    Instant startAt,
    Instant endAt,
    Integer requestedUnits,
    UUID requestedHolderId,
    List<ReservationLineRequest> lines
) {

    public CreateReservationCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public CreateReservationCommand(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits,
        UUID requestedHolderId
    ) {
        this(resourceId, startAt, endAt, requestedUnits, requestedHolderId, List.of());
    }

    public CreateReservationCommand(List<ReservationLineRequest> lines, UUID requestedHolderId) {
        this(null, null, null, null, requestedHolderId, lines);
    }

    public List<ReservationLineRequest> effectiveLines() {
        if (!lines.isEmpty()) {
            return lines;
        }
        if (resourceId != null || startAt != null || endAt != null || requestedUnits != null) {
            return List.of(new ReservationLineRequest(resourceId, startAt, endAt, requestedUnits));
        }
        return List.of();
    }
}
