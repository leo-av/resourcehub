package app.resourcehub.events.business.structs;

import java.util.UUID;

public record RecipientContact(
    UUID userId,
    String deliveryAddress,
    String displayLabel
) {
}
