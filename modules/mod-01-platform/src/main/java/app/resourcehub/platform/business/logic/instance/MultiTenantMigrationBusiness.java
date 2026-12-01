package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.TenantMigrationReport;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

public class MultiTenantMigrationBusiness {

    private final OrganizationRepository organizationRepository;
    private final TenantDatabaseAdminRepository tenantDbAdminRepository;
    private final PlatformAuditBusiness auditBusiness;
    private final Clock clock;

    public MultiTenantMigrationBusiness(
        OrganizationRepository organizationRepository,
        TenantDatabaseAdminRepository tenantDbAdminRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock
    ) {
        if (organizationRepository == null || tenantDbAdminRepository == null) {
            throw new IllegalArgumentException("organizationRepository and tenantDbAdminRepository are mandatory");
        }
        this.organizationRepository = organizationRepository;
        this.tenantDbAdminRepository = tenantDbAdminRepository;
        this.auditBusiness = auditBusiness;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public TenantMigrationReport migrateActiveOrganizations(ActorContext actor, String correlationId) {
        assertAuthorizedActor(actor);

        List<StoredOrganization> activeOrgs = organizationRepository.findAll().stream()
            .filter(org -> "ACTIVE".equals(org.status()))
            .toList();

        int migrated = 0;
        int failed = 0;
        List<String> failures = new ArrayList<>();

        for (StoredOrganization org : activeOrgs) {
            try {
                String schemaVersion = tenantDbAdminRepository.migrateTenantDatabase(org.dbName());
                organizationRepository.updateSchemaVersion(org.id(), schemaVersion, clock.instant());
                migrated++;
            } catch (RuntimeException ex) {
                failed++;
                String reason = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                failures.add(org.slug() + ": " + reason);
            }
        }

        if (auditBusiness != null) {
            auditBusiness.record(
                correlationId,
                actor.actorType() == ActorType.PLATFORM_ADMIN ? actor.userId() : null,
                null,
                "TENANT_BATCH_MIGRATION",
                failed == 0 ? "ACCEPTED" : "REJECTED",
                failed == 0 ? null : ErrorCode.INTERNAL_ERROR.name(),
                "{\"active\":" + activeOrgs.size() + ",\"migrated\":" + migrated + ",\"failed\":" + failed + "}"
            );
        }

        return new TenantMigrationReport(activeOrgs.size(), migrated, failed, failures);
    }

    private static void assertAuthorizedActor(ActorContext actor) {
        if (actor == null) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        boolean isPa = actor.actorType() == ActorType.PLATFORM_ADMIN
            && actor.operationalScope() == OperationalScope.PLATFORM
            && "PA".equals(actor.actorRole());
        boolean isSys = actor.actorType() == ActorType.SYSTEM
            && actor.operationalScope() == OperationalScope.SYSTEM;
        if (!isPa && !isSys) {
            throw new PlatformBusinessException(
                ErrorCode.NO_PERMISSION,
                "Multi-tenant batch migration requires ACT-PA or ACT-SYS"
            );
        }
    }
}
