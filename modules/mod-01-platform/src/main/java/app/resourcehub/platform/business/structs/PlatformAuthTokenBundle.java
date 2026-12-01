package app.resourcehub.platform.business.structs;

import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Instant;
import java.util.UUID;

public record PlatformAuthTokenBundle(
    String tokenType,
    String accessToken,
    Instant expiresAt,
    UUID adminId,
    ActorType actorType,
    String actorRole,
    OperationalScope operationalScope
) {
}
