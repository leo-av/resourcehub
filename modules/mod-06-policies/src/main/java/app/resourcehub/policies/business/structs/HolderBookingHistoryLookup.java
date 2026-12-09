package app.resourcehub.policies.business.structs;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@FunctionalInterface
public interface HolderBookingHistoryLookup {

    List<Instant> findActiveBookingStartInstants(
        UUID holderId,
        Instant windowStart,
        Instant windowEnd,
        UUID excludeReservationId
    );
}
