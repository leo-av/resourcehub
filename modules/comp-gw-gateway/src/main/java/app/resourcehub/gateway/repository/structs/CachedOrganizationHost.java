package app.resourcehub.gateway.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record CachedOrganizationHost(
    UUID organizationId,
    String slug,
    String status,
    Instant cachedAt
) {
}
