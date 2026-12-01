package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record ProfessionalSessionCancelResult(
    UUID sessionResourceId,
    Instant sessionStartAt,
    Instant sessionEndAt,
    int cancelledReservationsCount,
    List<UUID> cancelledReservationIds,
    List<UUID> affectedHolderUserIds,
    int notificationsEmitted
) {

    public ProfessionalSessionCancelResult {
        cancelledReservationIds = cancelledReservationIds == null
            ? List.of()
            : List.copyOf(cancelledReservationIds);
        affectedHolderUserIds = affectedHolderUserIds == null
            ? List.of()
            : List.copyOf(affectedHolderUserIds);
    }
}
