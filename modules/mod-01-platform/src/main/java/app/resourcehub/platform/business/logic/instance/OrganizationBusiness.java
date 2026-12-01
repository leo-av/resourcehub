package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.OrganizationStatus;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public class OrganizationBusiness {

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9-]{1,63}$");

    private final OrganizationRepository organizationRepository;
    private final TenantDatabaseAdminRepository tenantDbAdminRepository;
    private final TenantConnectionRepository tenantConnectionRepository;
    private final PlatformAuditBusiness auditBusiness;
    private final Clock clock;

    public OrganizationBusiness(OrganizationRepository organizationRepository) {
        this(organizationRepository, null, null, null, Clock.systemUTC());
    }

    public OrganizationBusiness(
        OrganizationRepository organizationRepository,
        TenantDatabaseAdminRepository tenantDbAdminRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock
    ) {
        this(organizationRepository, tenantDbAdminRepository, null, auditBusiness, clock);
    }

    public OrganizationBusiness(
        OrganizationRepository organizationRepository,
        TenantDatabaseAdminRepository tenantDbAdminRepository,
        TenantConnectionRepository tenantConnectionRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock
    ) {
        if (organizationRepository == null) {
            throw new IllegalArgumentException("organizationRepository must not be null");
        }
        this.organizationRepository = organizationRepository;
        this.tenantDbAdminRepository = tenantDbAdminRepository;
        this.tenantConnectionRepository = tenantConnectionRepository;
        this.auditBusiness = auditBusiness;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public Organization resolveActiveOrgBySlug(String orgSlug) {
        validateSlug(orgSlug);
        StoredOrganization stored = organizationRepository.findBySlug(orgSlug)
            .orElseThrow(() -> new PlatformBusinessException(ErrorCode.NOT_FOUND, "Organization not found"));
        Organization mapped = mapStoredToDomain(stored);
        if (!mapped.isOperational()) {
            throw new PlatformBusinessException(
                ErrorCode.ORGANIZATION_NOT_ACTIVE,
                "Organization '" + orgSlug + "' is in status " + mapped.status()
            );
        }
        return mapped;
    }

    public Optional<Organization> findBySlug(String orgSlug) {
        validateSlug(orgSlug);
        return organizationRepository.findBySlug(orgSlug).map(OrganizationBusiness::mapStoredToDomain);
    }

    public Optional<Organization> findById(UUID id) {
        if (id == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        return organizationRepository.findById(id).map(OrganizationBusiness::mapStoredToDomain);
    }

    public List<Organization> listOrganizations() {
        return organizationRepository.findAll().stream()
            .map(OrganizationBusiness::mapStoredToDomain)
            .toList();
    }

    public List<Organization> listOrganizations(ActorContext actor) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        return listOrganizations();
    }

    public Organization suspendOrganization(ActorContext actor, UUID organizationId, String correlationId) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        Organization current = requireExisting(organizationId);
        if (current.status() != OrganizationStatus.ACTIVE) {
            recordAudit(correlationId, actor.userId(), organizationId, "ORG_SUSPEND",
                "REJECTED", ErrorCode.TRANSITION_NOT_ALLOWED.name());
            throw new PlatformBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Only ACTIVE organizations can be suspended"
            );
        }
        if (tenantConnectionRepository != null) {
            tenantConnectionRepository.evictTenantPool(organizationId);
        }
        organizationRepository.updateStatus(organizationId, OrganizationStatus.SUSPENDED.name(), clock.instant());
        recordAudit(correlationId, actor.userId(), organizationId, "ORG_SUSPEND", "ACCEPTED", null);
        return mapStoredToDomain(organizationRepository.findById(organizationId).orElseThrow());
    }

    public Organization reactivateOrganization(ActorContext actor, UUID organizationId, String correlationId) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        Organization current = requireExisting(organizationId);
        if (current.status() != OrganizationStatus.SUSPENDED) {
            recordAudit(correlationId, actor.userId(), organizationId, "ORG_REACTIVATE",
                "REJECTED", ErrorCode.TRANSITION_NOT_ALLOWED.name());
            throw new PlatformBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Only SUSPENDED organizations can be reactivated"
            );
        }
        organizationRepository.updateStatus(organizationId, OrganizationStatus.ACTIVE.name(), clock.instant());
        recordAudit(correlationId, actor.userId(), organizationId, "ORG_REACTIVATE", "ACCEPTED", null);
        return mapStoredToDomain(organizationRepository.findById(organizationId).orElseThrow());
    }

    public Organization archiveOrganization(ActorContext actor, UUID organizationId, String correlationId) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        Organization current = requireExisting(organizationId);
        if (current.status() == OrganizationStatus.ARCHIVED) {
            recordAudit(correlationId, actor.userId(), organizationId, "ORG_ARCHIVE",
                "REJECTED", ErrorCode.TRANSITION_NOT_ALLOWED.name());
            throw new PlatformBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Organization is already ARCHIVED"
            );
        }
        if (tenantConnectionRepository != null) {
            tenantConnectionRepository.evictTenantPool(organizationId);
        }
        if (tenantDbAdminRepository != null) {
            tenantDbAdminRepository.dropDatabaseIfExists(current.dbName());
        }
        Instant now = clock.instant();
        organizationRepository.markArchived(organizationId, now);
        recordAudit(correlationId, actor.userId(), organizationId, "ORG_ARCHIVE", "ACCEPTED", null);
        return mapStoredToDomain(organizationRepository.findById(organizationId).orElseThrow());
    }

    private Organization requireExisting(UUID organizationId) {
        if (organizationId == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        return organizationRepository.findById(organizationId)
            .map(OrganizationBusiness::mapStoredToDomain)
            .orElseThrow(() -> new PlatformBusinessException(ErrorCode.NOT_FOUND, "Organization not found"));
    }

    private void recordAudit(
        String correlationId,
        UUID adminId,
        UUID orgId,
        String opCode,
        String outcome,
        String rejectionCategory
    ) {
        if (auditBusiness != null) {
            auditBusiness.record(correlationId, adminId, orgId, opCode, outcome, rejectionCategory, "{}");
        }
    }

    private static void validateSlug(String orgSlug) {
        if (orgSlug == null || !SLUG_PATTERN.matcher(orgSlug).matches()) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "orgSlug must match ^[a-z0-9-]{1,63}$"
            );
        }
    }

    public static Organization mapStoredToDomain(StoredOrganization stored) {
        OrganizationStatus status;
        try {
            status = OrganizationStatus.valueOf(stored.status());
        } catch (IllegalArgumentException ex) {
            throw new PlatformBusinessException(
                ErrorCode.INTERNAL_ERROR,
                "Unknown organization status stored in database: " + stored.status()
            );
        }
        return new Organization(
            stored.id(),
            stored.slug(),
            stored.name(),
            status,
            stored.initialTimeZoneId(),
            stored.dbHost(),
            stored.dbPort(),
            stored.dbName(),
            stored.currentSchemaVersion(),
            stored.createdAt(),
            stored.updatedAt(),
            stored.archivedAt()
        );
    }
}
