package app.resourcehub.platform.business.structs;

import java.time.Instant;
import java.util.UUID;

public record PlatformAdminAccount(
    UUID id,
    String adminAddress,
    String displayName,
    String status,
    Instant createdAt,
    Instant updatedAt
) {
}
