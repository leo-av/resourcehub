package app.resourcehub.platform.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredTenantPoolStats(
    UUID organizationId,
    String dbName,
    int maxPoolSize,
    Instant createdAt,
    Instant lastAccessedAt,
    boolean closed
) {
}
