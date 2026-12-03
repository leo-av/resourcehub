package app.resourcehub.platform;

import app.resourcehub.platform.business.logic.instance.MultiTenantJobBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuditBusiness;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.TenantExpirationJobReport;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.platform.repository.structs.StoredPlatformAuditEntry;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-056 [PRU-01 / ADR-016] — MultiTenantJobBusiness expiración iterativa multi-tenant")
class MultiTenantJobBusinessTest {

    private static final Instant T0 = Instant.parse("2026-12-03T10:00:00Z");

    @Test
    @DisplayName("Debe iterar solo orgs ACTIVE, sumar expiradas, aislar fallos y auditar")
    void shouldIterateActiveOrganizationsOnlyIsolateFailuresAndAudit() {
        InMemoryOrgRepository orgRepo = new InMemoryOrgRepository();
        UUID orgAId = UUID.fromString("01936a00-0010-7000-8000-000000000001");
        UUID orgSId = UUID.fromString("01936a00-0010-7000-8000-000000000002");
        UUID orgBId = UUID.fromString("01936a00-0010-7000-8000-000000000003");
        orgRepo.insert(new StoredOrganization(
            orgAId, "org-alfa", "Org Alfa", "ACTIVE", "UTC", "localhost", 5432, "rh_alfa", "13", T0, T0, null
        ));
        orgRepo.insert(new StoredOrganization(
            orgSId, "org-susp", "Org Susp", "SUSPENDED", "UTC", "localhost", 5432, "rh_susp", "13", T0, T0, null
        ));
        orgRepo.insert(new StoredOrganization(
            orgBId, "org-beta", "Org Beta", "ACTIVE", "UTC", "localhost", 5432, "rh_beta", "13", T0, T0, null
        ));

        InMemoryPlatformAuditRepository auditRepo = new InMemoryPlatformAuditRepository();
        PlatformAuditBusiness auditBiz = new PlatformAuditBusiness(auditRepo, Clock.fixed(T0, ZoneOffset.UTC));
        List<String> visitedSlugs = new ArrayList<>();

        MultiTenantJobBusiness jobBusiness = new MultiTenantJobBusiness(
            orgRepo,
            null,
            auditBiz,
            Clock.fixed(T0, ZoneOffset.UTC),
            (org, now, corrId) -> {
                visitedSlugs.add(org.slug());
                if ("org-alfa".equals(org.slug())) {
                    return 3;
                }
                throw new IllegalStateException("Tenant DB unreachable");
            }
        );

        ActorContext sysActor = new ActorContext(
            null, null, ActorType.SYSTEM, "SYS", OperationalScope.SYSTEM, null, Set.of()
        );
        TenantExpirationJobReport report = jobBusiness.expirePendingReservationsAcrossActiveTenants(
            sysActor, T0, "corr-job-1"
        );

        assertThat(visitedSlugs).containsExactly("org-alfa", "org-beta");
        assertThat(report.activeOrganizationsScanned()).isEqualTo(2);
        assertThat(report.organizationsSucceeded()).isEqualTo(1);
        assertThat(report.organizationsFailed()).isEqualTo(1);
        assertThat(report.totalExpiredReservations()).isEqualTo(3);
        assertThat(report.failureDetails()).hasSize(1);
        assertThat(report.failureDetails().getFirst()).contains("org-beta");
        assertThat(auditRepo.entries).hasSize(1);
        assertThat(auditRepo.entries.getFirst().operationCode()).isEqualTo("TENANT_PENDING_EXPIRATION_JOB");
        assertThat(auditRepo.entries.getFirst().outcome()).isEqualTo("REJECTED");

        MultiTenantJobBusiness happyJob = new MultiTenantJobBusiness(
            orgRepo,
            null,
            auditBiz,
            Clock.fixed(T0, ZoneOffset.UTC),
            (org, now, corrId) -> 2
        );
        ActorContext paActor = new ActorContext(
            UUID.randomUUID(), null, ActorType.PLATFORM_ADMIN, "PA", OperationalScope.PLATFORM, null, Set.of()
        );
        TenantExpirationJobReport okReport = happyJob.expirePendingReservationsAcrossActiveTenants(
            paActor, null, "corr-job-2"
        );
        assertThat(okReport.organizationsSucceeded()).isEqualTo(2);
        assertThat(okReport.organizationsFailed()).isZero();
        assertThat(okReport.totalExpiredReservations()).isEqualTo(4);
        assertThat(auditRepo.entries).hasSize(2);
        assertThat(auditRepo.entries.get(1).outcome()).isEqualTo("ACCEPTED");
    }

    @Test
    @DisplayName("Debe validar constructor y exigir ACT-PA o ACT-SYS estrictamente")
    void shouldGuardConstructorAndActorAuthorization() {
        InMemoryOrgRepository orgRepo = new InMemoryOrgRepository();
        MultiTenantJobBusiness jobBusiness = new MultiTenantJobBusiness(
            orgRepo, null, null, Clock.fixed(T0, ZoneOffset.UTC), (org, now, corrId) -> 0
        );

        assertThatThrownBy(() -> new MultiTenantJobBusiness(null, null, null, null, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(catchThrowableOfType(
            () -> jobBusiness.expirePendingReservationsAcrossActiveTenants(null, T0, "corr-null"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);

        ActorContext tenantAdmin = new ActorContext(
            UUID.randomUUID(), UUID.randomUUID(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null,
            Set.of()
        );
        assertThat(catchThrowableOfType(
            () -> jobBusiness.expirePendingReservationsAcrossActiveTenants(tenantAdmin, T0, "corr-denied"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);
    }

    private static final class InMemoryOrgRepository extends OrganizationRepository {
        private final Map<UUID, StoredOrganization> rows = new LinkedHashMap<>();

        @Override
        public StoredOrganization insert(StoredOrganization org) {
            rows.put(org.id(), org);
            return org;
        }

        @Override
        public List<StoredOrganization> findAll() {
            return List.copyOf(rows.values());
        }
    }

    private static final class InMemoryPlatformAuditRepository extends PlatformAuditRepository {
        private final List<StoredPlatformAuditEntry> entries = new ArrayList<>();

        @Override
        public StoredPlatformAuditEntry insert(StoredPlatformAuditEntry entry) {
            entries.add(entry);
            return entry;
        }
    }
}
