package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.util.UUID;

public record JoinWaitlistCommand(
    UUID resourceId,
    Instant startAt,
    Instant endAt,
    Integer requestedUnits,
    WaitlistPromotionMode promotionMode,
    UUID requestedHolderId
) {

    public JoinWaitlistCommand(
        UUID resourceId,
        Instant startAt,
        Instant endAt,
        Integer requestedUnits,
        WaitlistPromotionMode promotionMode
    ) {
        this(resourceId, startAt, endAt, requestedUnits, promotionMode, null);
    }
}
