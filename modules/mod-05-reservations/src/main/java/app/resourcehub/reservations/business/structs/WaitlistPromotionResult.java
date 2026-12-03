package app.resourcehub.reservations.business.structs;

import java.util.List;

public record WaitlistPromotionResult(
    int promotedCount,
    int expiredOfferCount,
    List<WaitlistEntry> updatedEntries,
    List<Reservation> createdReservations
) {

    public WaitlistPromotionResult {
        updatedEntries = updatedEntries == null ? List.of() : List.copyOf(updatedEntries);
        createdReservations = createdReservations == null ? List.of() : List.copyOf(createdReservations);
    }
}
