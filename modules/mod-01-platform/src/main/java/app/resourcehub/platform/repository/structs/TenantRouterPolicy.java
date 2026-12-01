package app.resourcehub.platform.repository.structs;

import java.time.Duration;

public record TenantRouterPolicy(
    int maxTotalConnections,
    int maxConnectionsPerTenant,
    int maxActivePools,
    Duration idleTtl,
    Duration connectionTimeout
) {

    public TenantRouterPolicy {
        if (maxTotalConnections < 1) {
            throw new PlatformRepositoryException("maxTotalConnections must be >= 1");
        }
        if (maxConnectionsPerTenant < 1 || maxConnectionsPerTenant > maxTotalConnections) {
            throw new PlatformRepositoryException(
                "maxConnectionsPerTenant must be in [1, maxTotalConnections]"
            );
        }
        if (maxActivePools < 1) {
            throw new PlatformRepositoryException("maxActivePools must be >= 1");
        }
        if (idleTtl == null || idleTtl.isNegative()) {
            throw new PlatformRepositoryException("idleTtl must be non-null and >= 0");
        }
        if (connectionTimeout == null || connectionTimeout.isNegative() || connectionTimeout.isZero()) {
            throw new PlatformRepositoryException("connectionTimeout must be positive");
        }
    }

    public static TenantRouterPolicy defaults() {
        return new TenantRouterPolicy(
            40,
            4,
            20,
            Duration.ofMinutes(5),
            Duration.ofSeconds(10)
        );
    }
}
