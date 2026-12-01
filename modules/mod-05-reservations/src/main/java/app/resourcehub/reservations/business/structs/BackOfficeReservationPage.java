package app.resourcehub.reservations.business.structs;

import java.util.List;

public record BackOfficeReservationPage(
    List<BackOfficeReservation> items,
    int page,
    int size,
    long totalItems,
    int totalPages
) {

    public BackOfficeReservationPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
