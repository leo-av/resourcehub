package app.resourcehub.resources.business.structs;

import java.time.Instant;
import java.util.UUID;

@FunctionalInterface
public interface FutureOccupancyCheckPort {

    int maxCommittedFutureUnits(UUID resourceId, Instant fromInclusive);
}
