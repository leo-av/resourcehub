package app.resourcehub.reservations.business.structs;

import app.resourcehub.availability.business.structs.TemporalBlock;
import java.util.List;
import java.util.UUID;

public record ForcedManualBlockResult(
    TemporalBlock block,
    int cancelledReservationsCount,
    List<UUID> cancelledReservationIds,
    List<UUID> notifiedHolderIds,
    int notificationsEmitted
) {
    public ForcedManualBlockResult {
        cancelledReservationIds = cancelledReservationIds == null ? List.of() : List.copyOf(cancelledReservationIds);
        notifiedHolderIds = notifiedHolderIds == null ? List.of() : List.copyOf(notifiedHolderIds);
    }
}
