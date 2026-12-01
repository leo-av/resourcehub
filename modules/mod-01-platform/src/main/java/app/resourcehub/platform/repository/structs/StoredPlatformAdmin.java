package app.resourcehub.platform.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredPlatformAdmin(
    UUID id,
    String adminAddress,
    String displayName,
    String credentialDigest,
    String status,
    Instant createdAt,
    Instant updatedAt
) {
}
