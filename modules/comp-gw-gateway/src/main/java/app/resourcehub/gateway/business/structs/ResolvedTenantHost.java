package app.resourcehub.gateway.business.structs;

import java.util.UUID;

public record ResolvedTenantHost(
    UUID organizationId,
    String slug,
    boolean platformHost
) {
}
