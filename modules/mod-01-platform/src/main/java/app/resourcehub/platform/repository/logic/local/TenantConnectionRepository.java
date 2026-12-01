package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.base.TenantConnectionRouter;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.platform.repository.structs.StoredTenantPoolStats;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

public class TenantConnectionRepository {

    private final TenantConnectionRouter router;
    private final OrganizationRepository organizationRepository;

    public TenantConnectionRepository() {
        this(null, null);
    }

    public TenantConnectionRepository(
        TenantConnectionRouter router,
        OrganizationRepository organizationRepository
    ) {
        this.router = router;
        this.organizationRepository = organizationRepository;
    }

    public DataSource openTenantDataSource(UUID organizationId) {
        if (router == null || organizationRepository == null) {
            throw new PlatformRepositoryException("TenantConnectionRepository is not initialized");
        }
        if (organizationId == null) {
            throw new PlatformRepositoryException("organizationId must not be null");
        }
        StoredOrganization org = organizationRepository.findById(organizationId)
            .orElseThrow(() -> new PlatformRepositoryException(
                "Organization not found for tenant routing: " + organizationId
            ));
        if (!"ACTIVE".equals(org.status())) {
            throw new PlatformRepositoryException(
                "Cannot open tenant pool for non-ACTIVE organization " + org.slug() + ": " + org.status()
            );
        }
        return router.resolveOrCreateDataSource(
            org.id(),
            org.dbHost(),
            org.dbPort(),
            org.dbName()
        );
    }

    public boolean evictTenantPool(UUID organizationId) {
        return router != null && router.evict(organizationId);
    }

    public int evictIdlePools() {
        return router == null ? 0 : router.evictIdleEntries();
    }

    public List<StoredTenantPoolStats> listPoolStats() {
        return router == null ? List.of() : router.snapshotStats();
    }

    public int reservedConnections() {
        return router == null ? 0 : router.totalReservedConnections();
    }

    public void closeAll() {
        if (router != null) {
            router.close();
        }
    }
}
