package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BlockConflictPreview(
    UUID resourceId,
    Instant startAt,
    Instant endAt,
    int conflictingCount,
    List<ConflictingReservationItem> conflictingReservations,
    boolean requiresForceConfirmation
) {
    public BlockConflictPreview {
        conflictingReservations = conflictingReservations == null ? List.of() : List.copyOf(conflictingReservations);
    }
}
