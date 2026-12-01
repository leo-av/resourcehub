package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ModifyReservationCommand(
    UUID resourceId,
    Instant startAt,
    Instant endAt,
    Integer requestedUnits,
    List<ReservationLineRequest> lines
) {

    public ModifyReservationCommand {
        lines = lines == null ? List.of() : List.copyOf(lines);
    }

    public ModifyReservationCommand(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits
    ) {
        this(resourceId, startAt, endAt, requestedUnits, List.of());
    }

    public ModifyReservationCommand(List<ReservationLineRequest> lines) {
        this(null, null, null, null, lines);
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
