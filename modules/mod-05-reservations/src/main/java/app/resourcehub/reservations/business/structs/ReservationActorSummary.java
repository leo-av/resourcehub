package app.resourcehub.reservations.business.structs;

import java.util.UUID;

public record ReservationActorSummary(
    UUID userId,
    String displayName,
    boolean anonymized
) {

    public static final String ANONYMIZED_LABEL = "Usuario eliminado (RGPD)";
}
