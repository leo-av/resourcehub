package app.resourcehub.platform;

import app.resourcehub.platform.api.A;
import app.resourcehub.platform.api.logic.services.ConsoleOrganizationSettingsService;
import app.resourcehub.platform.api.logic.services.PlatformAuditService;
import app.resourcehub.platform.api.logic.services.PlatformAuthService;
import app.resourcehub.platform.api.logic.services.PlatformOrganizationService;
import app.resourcehub.platform.business.B;
import app.resourcehub.platform.business.logic.instance.OrgSettingsBusiness;
import app.resourcehub.platform.business.logic.instance.OrganizationBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuditBusiness;
import app.resourcehub.platform.business.logic.instance.PlatformAuthBusiness;
import app.resourcehub.platform.business.logic.instance.ProvisioningBusiness;
import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.InitialTenantAdminSeed;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.OrganizationSettings;
import app.resourcehub.platform.business.structs.OrganizationStatus;
import app.resourcehub.platform.business.structs.PlatformAdminAccount;
import app.resourcehub.platform.business.structs.PlatformAuditEntry;
import app.resourcehub.platform.business.structs.PlatformAuditPage;
import app.resourcehub.platform.business.structs.PlatformAuthTokenBundle;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.PlatformLoginCommand;
import app.resourcehub.platform.business.structs.PlatformOrganizationDetail;
import app.resourcehub.platform.business.structs.ProvisioningStepCode;
import app.resourcehub.platform.business.structs.ProvisioningStepStatus;
import app.resourcehub.platform.business.structs.UpdateOrganizationSettingsCommand;
import app.resourcehub.platform.repository.R;
import app.resourcehub.platform.repository.logic.local.ErrorCatalogRepository;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAdminRepository;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.logic.local.ProvisioningStepRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import app.resourcehub.platform.repository.structs.StoredPlatformAdmin;
import app.resourcehub.platform.repository.structs.StoredPlatformAuditEntry;
import app.resourcehub.platform.repository.structs.StoredProvisioningStep;
import app.resourcehub.shared.api.structs.PageResponse;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-032 & TT-033 [PRU-01] — Aprovisionamiento AC-001, Ciclo de Vida Org, Settings Console y Auth PA")
class PlatformProvisioningAndLifecycleTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-12-01T08:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private InMemoryOrganizationRepository organizationRepository;
    private InMemoryProvisioningStepRepository stepRepository;
    private InMemoryPlatformAdminRepository adminRepository;
    private InMemoryPlatformAuditRepository auditRepository;
    private InMemoryOrgSettingsRepository orgSettingsRepository;
    private InMemoryTenantDatabaseAdminRepository tenantDbAdminRepository;
    private PlatformAuditBusiness auditBusiness;
    private PlatformAuthBusiness authBusiness;
    private ProvisioningBusiness provisioningBusiness;
    private OrganizationBusiness organizationBusiness;
    private OrgSettingsBusiness orgSettingsBusiness;
    private AtomicBoolean failMigrateStep;
    private AtomicBoolean failWithoutMessage;
    private List<InitialTenantAdminSeed> seededAdmins;

    @BeforeEach
    void setUp() {
        organizationRepository = new InMemoryOrganizationRepository();
        stepRepository = new InMemoryProvisioningStepRepository();
        adminRepository = new InMemoryPlatformAdminRepository();
        auditRepository = new InMemoryPlatformAuditRepository();
        orgSettingsRepository = new InMemoryOrgSettingsRepository();
        tenantDbAdminRepository = new InMemoryTenantDatabaseAdminRepository(orgSettingsRepository);
        failMigrateStep = new AtomicBoolean(false);
        failWithoutMessage = new AtomicBoolean(false);
        seededAdmins = new ArrayList<>();

        R.init(
            organizationRepository,
            new ErrorCatalogRepository(),
            orgSettingsRepository,
            stepRepository,
            adminRepository,
            auditRepository,
            tenantDbAdminRepository
        );
        B.init(
            FIXED_CLOCK,
            seededAdmins::add,
            stepCode -> {
                if (stepCode == ProvisioningStepCode.MIGRATE && failMigrateStep.get()) {
                    if (failWithoutMessage.get()) {
                        throw new IllegalStateException();
                    }
                    throw new IllegalStateException("Injected failure on MIGRATE step");
                }
            }
        );
        A.init();

        auditBusiness = B.platformAudit();
        authBusiness = B.platformAuth();
        provisioningBusiness = B.provisioning();
        organizationBusiness = B.organization();
        orgSettingsBusiness = B.orgSettings();
    }

    @AfterEach
    void tearDown() {
        XF.terminate();
    }

    @Test
    @DisplayName("AC-001: Fallo en paso 3 MIGRATE deja pasos 1-2 COMPLETED y resumeProvisioning activa sin duplicar")
    void shouldFailOnMigrateStepAndResumeIdempotentlyToActive() {
        PlatformAdminAccount pa = authBusiness.registerPlatformAdmin(
            "root@platform.test", "Platform Admin", "PaSecret2026!".toCharArray()
        );
        PlatformAuthTokenBundle bundle = authBusiness.login(
            new PlatformLoginCommand("root@platform.test", "PaSecret2026!".toCharArray()),
            "corr-pa-login"
        );
        ActorContext paActor = authBusiness.validateToken(bundle.accessToken());
        assertThat(paActor.userId()).isEqualTo(pa.id());
        assertThat(paActor.actorType()).isEqualTo(ActorType.PLATFORM_ADMIN);
        assertThat(paActor.operationalScope()).isEqualTo(OperationalScope.PLATFORM);

        failMigrateStep.set(true);
        CreateOrganizationCommand cmd = new CreateOrganizationCommand(
            "org-alfa",
            "Centro Alfa",
            "Europe/Madrid",
            "ad@org-alfa.test",
            "Admin Alfa",
            "AlfaAdmin2026!".toCharArray()
        );
        PlatformBusinessException migrateFail = catchThrowableOfType(
            () -> provisioningBusiness.createAndProvision(paActor, cmd, "corr-prov-1"),
            PlatformBusinessException.class
        );
        assertThat(migrateFail.getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);

        StoredOrganization partialOrg = organizationRepository.findBySlug("org-alfa").orElseThrow();
        assertThat(partialOrg.status()).isEqualTo("PROVISIONING");
        List<StoredProvisioningStep> afterFailSteps = stepRepository.findByOrganizationId(partialOrg.id());
        assertThat(afterFailSteps).hasSize(6);
        assertThat(afterFailSteps.get(0).status()).isEqualTo("COMPLETED");
        assertThat(afterFailSteps.get(1).status()).isEqualTo("COMPLETED");
        assertThat(afterFailSteps.get(2).status()).isEqualTo("FAILED");
        assertThat(afterFailSteps.get(2).attemptCount()).isEqualTo(1);
        assertThat(tenantDbAdminRepository.createDbCalls.get()).isEqualTo(1);
        assertThat(seededAdmins).isEmpty();

        failMigrateStep.set(false);
        PlatformOrganizationDetail resumed = provisioningBusiness.resumeProvisioning(
            paActor,
            partialOrg.id(),
            cmd,
            "corr-prov-resume"
        );
        assertThat(resumed.organization().status()).isEqualTo(OrganizationStatus.ACTIVE);
        assertThat(resumed.steps()).allSatisfy(s -> assertThat(s.status()).isEqualTo(ProvisioningStepStatus.COMPLETED));
        assertThat(tenantDbAdminRepository.createDbCalls.get()).isEqualTo(1);
        assertThat(seededAdmins).hasSize(1);
        assertThat(seededAdmins.getFirst().adminAddress()).isEqualTo("ad@org-alfa.test");

        PlatformOrganizationDetail fetched = provisioningBusiness.getOrganizationDetail(paActor, partialOrg.id());
        assertThat(fetched.organization().id()).isEqualTo(partialOrg.id());

        PlatformAuditPage auditPage = auditBusiness.listAuditLogs(paActor, 1, 20);
        assertThat(auditPage.items()).extracting(PlatformAuditEntry::outcome).contains("ACCEPTED", "REJECTED");
    }

    @Test
    @DisplayName("Provisioning: validaciones de comando, slug duplicado, 23505, truncate dbName y errores de resume")
    void shouldValidateProvisioningCommandsDuplicateConflictsAndMissingSteps() {
        ActorContext paActor = createAuthenticatedPaActor("prov-admin@platform.test");

        assertValidationFail(() -> provisioningBusiness.createAndProvision(paActor, null, "c1"));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("INVALID_SLUG", "Centro", "UTC", "a@b.c", "Admin", "p".toCharArray()),
            "c2"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand(null, "Centro", "UTC", "a@b.c", "Admin", "p".toCharArray()),
            "c2b"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "A", "UTC", "a@b.c", "Admin", "p".toCharArray()),
            "c3"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", null, "UTC", "a@b.c", "Admin", "p".toCharArray()),
            "c3b"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", " ", "a@b.c", "Admin", "p".toCharArray()),
            "c4"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", null, "a@b.c", "Admin", "p".toCharArray()),
            "c4b"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "Invalid/Zone", "a@b.c", "Admin", "p".toCharArray()),
            "c5"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", " ", "Admin", "p".toCharArray()),
            "c6"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", null, "Admin", "p".toCharArray()),
            "c6b"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", "a@b.c", " ", "p".toCharArray()),
            "c7"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", "a@b.c", null, "p".toCharArray()),
            "c7b"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", "a@b.c", "Admin", null),
            "c8"
        ));
        assertValidationFail(() -> provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("valid-slug", "Centro", "UTC", "a@b.c", "Admin", new char[0]),
            "c8b"
        ));

        // Explicit dbHost/dbPort and > 63 chars slug truncation
        String longSlug = "org-".concat("a".repeat(55));
        CreateOrganizationCommand explicitCmd = new CreateOrganizationCommand(
            longSlug,
            "Centro Largo",
            "Europe/Madrid",
            "ad@long.test",
            "Admin Largo",
            "Pass123!".toCharArray(),
            "pg-tenant-01.internal",
            5433
        );
        PlatformOrganizationDetail created = provisioningBusiness.createAndProvision(paActor, explicitCmd, "c-long");
        assertThat(created.organization().dbHost()).isEqualTo("pg-tenant-01.internal");
        assertThat(created.organization().dbPort()).isEqualTo(5433);
        assertThat(created.organization().dbName()).hasSize(63);

        // Duplicate slug via findBySlug
        PlatformBusinessException dup = catchThrowableOfType(
            () -> provisioningBusiness.createAndProvision(paActor, explicitCmd, "c-dup"),
            PlatformBusinessException.class
        );
        assertThat(dup.getErrorCode()).isEqualTo(ErrorCode.ALREADY_EXISTS);

        // Already ACTIVE -> resume rejected
        PlatformBusinessException resumeActive = catchThrowableOfType(
            () -> provisioningBusiness.resumeProvisioning(paActor, created.organization().id(), explicitCmd, "c-res"),
            PlatformBusinessException.class
        );
        assertThat(resumeActive.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // Null & unknown organizationId checks
        assertValidationFail(() -> provisioningBusiness.resumeProvisioning(paActor, null, explicitCmd, "c-null"));
        assertValidationFail(() -> provisioningBusiness.getOrganizationDetail(paActor, null));
        PlatformBusinessException missing = catchThrowableOfType(
            () -> provisioningBusiness.getOrganizationDetail(paActor, UUID.randomUUID()),
            PlatformBusinessException.class
        );
        assertThat(missing.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        PlatformBusinessException missingResume = catchThrowableOfType(
            () -> provisioningBusiness.resumeProvisioning(paActor, UUID.randomUUID(), explicitCmd, "c-miss"),
            PlatformBusinessException.class
        );
        assertThat(missingResume.getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        // SQL 23505 unique constraint on insert + non-23505 propagation
        organizationRepository.throwSqlStateOnInsert = "23505";
        CreateOrganizationCommand raceCmd = new CreateOrganizationCommand(
            "race-org", "Race Org", "Europe/Madrid", "ad@race.test", "Race", "Pass!".toCharArray(), "  ", null
        );
        assertThat(catchThrowableOfType(
            () -> provisioningBusiness.createAndProvision(paActor, raceCmd, "c-23505"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.ALREADY_EXISTS);

        organizationRepository.throwSqlStateOnInsert = "08001";
        assertThatThrownBy(() -> provisioningBusiness.createAndProvision(paActor, raceCmd, "c-08001"))
            .isInstanceOf(PlatformRepositoryException.class);
        organizationRepository.throwSqlStateOnInsert = null;

        // Exception without message during step hook
        failMigrateStep.set(true);
        failWithoutMessage.set(true);
        CreateOrganizationCommand hookCmd = new CreateOrganizationCommand(
            "hook-org", "Hook Org", "UTC", "ad@hook.test", "Hook", "Pass!".toCharArray()
        );
        assertThat(catchThrowableOfType(
            () -> provisioningBusiness.createAndProvision(paActor, hookCmd, "c-hook-nullmsg"),
            PlatformBusinessException.class
        ).getMessage()).contains("IllegalStateException");
        failWithoutMessage.set(false);
        failMigrateStep.set(false);

        // Resume with null override command + missing step error + null audit/hook constructor coverage
        UUID hookOrgId = organizationRepository.findBySlug("hook-org").orElseThrow().id();
        PlatformOrganizationDetail resumedWithoutSeed = provisioningBusiness.resumeProvisioning(
            paActor, hookOrgId, null, "c-res-nullseed"
        );
        assertThat(resumedWithoutSeed.organization().status()).isEqualTo(OrganizationStatus.ACTIVE);

        ProvisioningBusiness minimalProv = new ProvisioningBusiness(
            organizationRepository, stepRepository, tenantDbAdminRepository, null, null, null, null
        );
        assertThat(minimalProv).isNotNull();
        stepRepository.dropStepsForOrg(hookOrgId);
        organizationRepository.updateStatus(hookOrgId, OrganizationStatus.PROVISIONING.name(), FIXED_NOW);
        assertThat(catchThrowableOfType(
            () -> minimalProv.resumeProvisioning(paActor, hookOrgId, null, "c-missing-step"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
    }

    @Test
    @DisplayName("Ciclo de vida organizacion: suspend, reactivate, archive (DROP DATABASE RN-TRA-005) y errores")
    void shouldManageOrganizationLifecycleAndEnforceInvalidTransitions() {
        ActorContext paActor = createAuthenticatedPaActor("lifecycle-pa@platform.test");
        CreateOrganizationCommand cmd = new CreateOrganizationCommand(
            "org-beta", "Centro Beta", "Europe/Madrid", "ad@beta.test", "Beta Admin", "Pass123!".toCharArray()
        );
        Organization org = provisioningBusiness.createAndProvision(paActor, cmd, "c-beta").organization();
        assertThat(tenantDbAdminRepository.databaseExists(org.dbName())).isTrue();

        // Lookup helpers
        assertThat(organizationBusiness.resolveActiveOrgBySlug("org-beta").id()).isEqualTo(org.id());
        assertThat(organizationBusiness.findBySlug("org-beta")).isPresent();
        assertThat(organizationBusiness.findById(org.id())).isPresent();
        assertThat(organizationBusiness.listOrganizations(paActor)).hasSize(1);
        assertValidationFail(() -> organizationBusiness.findBySlug("BAD SLUG"));
        assertValidationFail(() -> organizationBusiness.findById(null));
        assertValidationFail(() -> organizationBusiness.suspendOrganization(paActor, null, "c-null"));
        assertThat(catchThrowableOfType(
            () -> organizationBusiness.resolveActiveOrgBySlug("no-such-org"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(catchThrowableOfType(
            () -> organizationBusiness.suspendOrganization(paActor, UUID.randomUUID(), "c-nf"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        // Invalid reactivate from ACTIVE -> E4 TRANSITION_NOT_ALLOWED
        assertThat(catchThrowableOfType(
            () -> organizationBusiness.reactivateOrganization(paActor, org.id(), "c-react-bad"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // Suspend ACTIVE -> SUSPENDED
        Organization suspended = organizationBusiness.suspendOrganization(paActor, org.id(), "c-susp");
        assertThat(suspended.status()).isEqualTo(OrganizationStatus.SUSPENDED);
        assertThat(catchThrowableOfType(
            () -> organizationBusiness.resolveActiveOrgBySlug("org-beta"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_ACTIVE);
    }

    @Test
    @DisplayName("Ciclo de vida: resolveActiveOrgBySlug rechaza SUSPENDED y archive ejecuta DROP DB irreversible")
    void shouldRejectNonOperationalSlugSuspendReactivateAndArchive() {
        ActorContext paActor = createAuthenticatedPaActor("archive-pa@platform.test");
        CreateOrganizationCommand cmd = new CreateOrganizationCommand(
            "org-gamma", "Centro Gamma", "UTC", "ad@gamma.test", "Gamma", "Pass123!".toCharArray()
        );
        Organization org = provisioningBusiness.createAndProvision(paActor, cmd, "c-gamma").organization();

        Organization suspended = organizationBusiness.suspendOrganization(paActor, org.id(), "c-s1");
        assertThat(suspended.status()).isEqualTo(OrganizationStatus.SUSPENDED);

        assertThat(catchThrowableOfType(
            () -> organizationBusiness.resolveActiveOrgBySlug("org-gamma"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_ACTIVE);

        assertThat(catchThrowableOfType(
            () -> organizationBusiness.suspendOrganization(paActor, org.id(), "c-s2"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        Organization reactivated = organizationBusiness.reactivateOrganization(paActor, org.id(), "c-r1");
        assertThat(reactivated.status()).isEqualTo(OrganizationStatus.ACTIVE);

        Organization archived = organizationBusiness.archiveOrganization(paActor, org.id(), "c-a1");
        assertThat(archived.status()).isEqualTo(OrganizationStatus.ARCHIVED);
        assertThat(archived.archivedAt()).isEqualTo(FIXED_NOW);
        assertThat(tenantDbAdminRepository.databaseExists(org.dbName())).isFalse();

        // Already ARCHIVED -> E4 TRANSITION_NOT_ALLOWED
        assertThat(catchThrowableOfType(
            () -> organizationBusiness.archiveOrganization(paActor, org.id(), "c-a2"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // Unknown DB status mapping & minimal/null guards
        assertThatThrownBy(() -> new OrganizationBusiness(null)).isInstanceOf(IllegalArgumentException.class);
        OrganizationBusiness minimalOrgBiz = new OrganizationBusiness(organizationRepository, null, null, null);
        assertValidationFail(() -> minimalOrgBiz.findBySlug(null));
        organizationRepository.updateStatus(org.id(), "CORRUPTED", FIXED_NOW);
        assertThat(catchThrowableOfType(
            () -> minimalOrgBiz.findById(org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.INTERNAL_ERROR);
        organizationRepository.updateStatus(org.id(), OrganizationStatus.SUSPENDED.name(), FIXED_NOW);
        assertThat(minimalOrgBiz.archiveOrganization(paActor, org.id(), "c-min-arch").status())
            .isEqualTo(OrganizationStatus.ARCHIVED);
    }

    @Test
    @DisplayName("Console Organization Settings: MG lectura, [Solo AD] escritura, scope AMB_03 y validaciones")
    void shouldEnforceConsoleOrganizationSettingsRbacAndValidation() {
        ActorContext paActor = createAuthenticatedPaActor("settings-pa@platform.test");
        Organization org = provisioningBusiness.createAndProvision(
            paActor,
            new CreateOrganizationCommand("org-set", "Centro Settings", "UTC", "ad@set.test", "Set", "P1!".toCharArray()),
            "c-set"
        ).organization();
        UUID otherOrgId = UUID.randomUUID();

        ActorContext adActor = consoleActor(org.id(), "AD", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext mgActor = consoleActor(org.id(), "MG", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext emActor = consoleActor(org.id(), "EM", OperationalScope.AMB_03_MANAGEMENT);
        ActorContext wrongScope = consoleActor(org.id(), "AD", OperationalScope.AMB_01_CLIENT);

        // MG can read
        OrganizationSettings readByMg = orgSettingsBusiness.getOrgSettings(mgActor, org.id());
        assertThat(readByMg.timeZoneId()).isEqualTo("UTC");
        assertThat(readByMg.defaultCurrencyCode()).isEqualTo("EUR");

        // Update command [Solo AD]
        UpdateOrganizationSettingsCommand validUpdate = new UpdateOrganizationSettingsCommand(
            "America/Bogota", "USD", (short) 4, 90, 20, 15, 30, 48, 24, true
        );
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.updateOrgSettings(mgActor, org.id(), validUpdate),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);

        OrganizationSettings updated = orgSettingsBusiness.updateOrgSettings(adActor, org.id(), validUpdate);
        assertThat(updated.timeZoneId()).isEqualTo("America/Bogota");
        assertThat(updated.defaultCurrencyCode()).isEqualTo("USD");
        assertThat(updated.allowStandardUserSpaceBooking()).isTrue();

        // Authz, scope, organization mismatch & null checks
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(null, org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(wrongScope, org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.SCOPE_VIOLATION);
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(emActor, org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NO_PERMISSION);
        assertValidationFail(() -> orgSettingsBusiness.getOrgSettings((UUID) null));
        assertValidationFail(() -> orgSettingsBusiness.getOrgSettings(adActor, null));
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(adActor, otherOrgId),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(consoleActor(null, "AD", OperationalScope.AMB_03_MANAGEMENT), org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(otherOrgId),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        orgSettingsRepository.singleton = Optional.empty();
        assertThat(catchThrowableOfType(
            () -> orgSettingsBusiness.getOrgSettings(org.id()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        // Command parameter validations
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(adActor, org.id(), null));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand(null, "EUR", (short) 3, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand(" ", "EUR", (short) 3, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("Bad/TZ", "EUR", (short) 3, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", null, (short) 3, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "eu", (short) 3, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 0, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 11, 10, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 0, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 2000, 5, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 0, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 501, 5, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 5, 0, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 5, 1001, 10, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 5, 5, 0, 12, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 5, 5, 10, 0, 12, false)
        ));
        assertValidationFail(() -> orgSettingsBusiness.updateOrgSettings(
            adActor, org.id(), new UpdateOrganizationSettingsCommand("UTC", "EUR", (short) 3, 10, 5, 5, 10, 12, 0, false)
        ));
        assertThat(new OrgSettingsBusiness(orgSettingsRepository)).isNotNull();
    }

    @Test
    @DisplayName("Seguridad ACT-PA, AuthBusiness branches, Audit paginacion y capa API A.* / toInternalProblem")
    void shouldCoverPlatformAuthAuditAndApiServices() {
        authBusiness.registerPlatformAdmin("pa@platform.test", "Platform Admin", "CorrectPass1!".toCharArray());

        // Duplicate registration & validation errors
        assertThat(catchThrowableOfType(
            () -> authBusiness.registerPlatformAdmin("PA@platform.test", "Dup", "Pass!".toCharArray()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.ALREADY_EXISTS);
        assertValidationFail(() -> authBusiness.registerPlatformAdmin(null, "Name", "P".toCharArray()));
        assertValidationFail(() -> authBusiness.registerPlatformAdmin(" ", "Name", "P".toCharArray()));
        assertValidationFail(() -> authBusiness.registerPlatformAdmin("x@y.z", " ", "P".toCharArray()));
        assertValidationFail(() -> authBusiness.registerPlatformAdmin("x@y.z", null, "P".toCharArray()));
        assertValidationFail(() -> authBusiness.registerPlatformAdmin("x@y.z", "Name", null));
        assertValidationFail(() -> authBusiness.registerPlatformAdmin("x@y.z", "Name", new char[0]));

        // Login validation + wrong credentials + unknown user + INACTIVE admin
        assertValidationFail(() -> authBusiness.login(null, "c1"));
        assertValidationFail(() -> authBusiness.login(new PlatformLoginCommand(null, "p".toCharArray()), "c2"));
        assertValidationFail(() -> authBusiness.login(new PlatformLoginCommand(" ", "p".toCharArray()), "c3"));
        assertValidationFail(() -> authBusiness.login(new PlatformLoginCommand("pa@platform.test", null), "c4"));
        assertValidationFail(() -> authBusiness.login(
            new PlatformLoginCommand("pa@platform.test", new char[0]), "c5"
        ));
        assertThat(catchThrowableOfType(
            () -> authBusiness.login(new PlatformLoginCommand("unknown@platform.test", "x".toCharArray()), "c6"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);
        assertThat(catchThrowableOfType(
            () -> authBusiness.login(new PlatformLoginCommand("pa@platform.test", "Wrong".toCharArray()), "c7"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        // API Services roundtrip through A.*
        PlatformAuthService authService = A.platformAuth();
        PlatformOrganizationService orgService = A.platformOrganizations();
        PlatformAuditService auditService = A.platformAudit();
        ConsoleOrganizationSettingsService settingsService = A.consoleOrgSettings();

        ResponseWrapper<PlatformAuthTokenBundle> loginResp = authService.login(
            new PlatformLoginCommand("pa@platform.test", "CorrectPass1!".toCharArray()),
            "req-api-login",
            FIXED_CLOCK
        );
        assertThat(loginResp.code()).isZero();
        assertThat(loginResp.description()).isEqualTo("OK");
        ActorContext paActor = authBusiness.validateToken(loginResp.data().accessToken());

        // Deactivate PA -> validateToken & login reject
        adminRepository.deactivate(paActor.userId());
        assertThat(catchThrowableOfType(
            () -> authBusiness.validateToken(loginResp.data().accessToken()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);
        assertThat(catchThrowableOfType(
            () -> authBusiness.login(new PlatformLoginCommand("pa@platform.test", "CorrectPass1!".toCharArray()), "c8"),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.INVALID_CREDENTIALS);

        adminRepository.clearAll();
        assertThat(catchThrowableOfType(
            () -> authBusiness.validateToken(loginResp.data().accessToken()),
            PlatformBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.UNAUTHENTICATED);

        // Re-register active PA for API service lifecycle checks
        ActorContext activePa = createAuthenticatedPaActor("api-pa@platform.test");
        CreateOrganizationCommand cmd = new CreateOrganizationCommand(
            "api-org", "API Org", "Europe/Madrid", "ad@api.test", "Api Admin", "Pass123!".toCharArray()
        );
        ResponseWrapper<PlatformOrganizationDetail> created = orgService.createOrganization(
            activePa, cmd, "req-create", FIXED_CLOCK
        );
        UUID orgId = created.data().organization().id();
        assertThat(orgService.getOrganization(activePa, orgId, null, null).data().organization().slug())
            .isEqualTo("api-org");
        ResponseWrapper<PageResponse<Organization>> listed = orgService.listOrganizations(
            activePa, 0, 500, "req-list", FIXED_CLOCK
        );
        assertThat(listed.data().items()).hasSize(1);
        assertThat(orgService.suspendOrganization(activePa, orgId, "req-s", FIXED_CLOCK).data().status())
            .isEqualTo(OrganizationStatus.SUSPENDED);
        assertThat(orgService.reactivateOrganization(activePa, orgId, "req-r", FIXED_CLOCK).data().status())
            .isEqualTo(OrganizationStatus.ACTIVE);
        assertThat(orgService.archiveOrganization(activePa, orgId, "req-a", FIXED_CLOCK).data().status())
            .isEqualTo(OrganizationStatus.ARCHIVED);

        ResponseWrapper<PageResponse<PlatformAuditEntry>> audits = auditService.listAuditLogs(
            activePa, 0, 0, "req-aud", FIXED_CLOCK
        );
        assertThat(audits.data().items()).isNotEmpty();

        ActorContext adActor = consoleActor(orgId, "AD", OperationalScope.AMB_03_MANAGEMENT);
        assertThat(settingsService.getSettings(adActor, orgId, "req-gs", FIXED_CLOCK).data().organizationId())
            .isEqualTo(orgId);
        assertThat(settingsService.updateSettings(
            adActor,
            orgId,
            new UpdateOrganizationSettingsCommand("Europe/Madrid", "EUR", (short) 3, 90, 20, 10, 20, 24, 12, true),
            "req-us",
            FIXED_CLOCK
        ).data().allowStandardUserSpaceBooking()).isTrue();

        // Empty audit page branch
        var emptyAuditBiz = new PlatformAuditBusiness(new InMemoryPlatformAuditRepository(), null);
        assertThat(emptyAuditBiz.listAuditLogs(activePa, 1, 10).totalPages()).isZero();

        // Problem mappers across services
        assertThat(authService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.INVALID_CREDENTIALS, "bad"), null, null
        ).status()).isEqualTo(401);
        assertThat(authService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "bad"), "/custom", "r1"
        ).status()).isEqualTo(400);
        assertThat(authService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.ALREADY_EXISTS, "dup"), "/custom", "r2"
        ).status()).isEqualTo(409);
        assertThat(authService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.NO_PERMISSION, "no"), "/custom", "r3"
        ).status()).isEqualTo(403);
        assertThat(authService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.INTERNAL_ERROR, "err"), "/custom", "r4"
        ).status()).isEqualTo(500);

        assertThat(orgService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.NOT_FOUND, "nf"), null, null
        ).status()).isEqualTo(404);
        assertThat(orgService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.TRANSITION_NOT_ALLOWED, "e4"), "/x", "r5"
        ).status()).isEqualTo(409);
        assertThat(orgService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.SCOPE_VIOLATION, "s"), "/x", "r6"
        ).status()).isEqualTo(403);

        assertThat(auditService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "u"), null, null
        ).status()).isEqualTo(401);
        assertThat(settingsService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.NO_PERMISSION, "np"), null, null
        ).status()).isEqualTo(403);
        assertThat(settingsService.toInternalProblem(
            new PlatformBusinessException(ErrorCode.NOT_FOUND, "nf"), "/s", "r7"
        ).status()).isEqualTo(404);
    }

    private ActorContext createAuthenticatedPaActor(String address) {
        PlatformAdminAccount pa = authBusiness.registerPlatformAdmin(
            address, "Admin PA", "PaSecret2026!".toCharArray()
        );
        PlatformAuthTokenBundle bundle = authBusiness.login(
            new PlatformLoginCommand(address, "PaSecret2026!".toCharArray()),
            "corr-auth"
        );
        ActorContext actor = authBusiness.validateToken(bundle.accessToken());
        assertThat(actor.userId()).isEqualTo(pa.id());
        return actor;
    }

    private static ActorContext consoleActor(UUID orgId, String role, OperationalScope scope) {
        return new ActorContext(
            UUID.randomUUID(),
            orgId,
            ActorType.USER,
            role,
            scope,
            null,
            Set.of()
        );
    }

    private static void assertValidationFail(org.assertj.core.api.ThrowableAssert.ThrowingCallable callable) {
        PlatformBusinessException ex = catchThrowableOfType(callable, PlatformBusinessException.class);
        assertThat(ex).isNotNull();
        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    private static final class InMemoryOrganizationRepository extends OrganizationRepository {

        private final Map<UUID, StoredOrganization> byId = new LinkedHashMap<>();
        private String throwSqlStateOnInsert;

        @Override
        public Optional<StoredOrganization> findBySlug(String slug) {
            return byId.values().stream().filter(o -> o.slug().equals(slug)).findFirst();
        }

        @Override
        public Optional<StoredOrganization> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public List<StoredOrganization> findAll() {
            return List.copyOf(byId.values());
        }

        @Override
        public StoredOrganization insert(StoredOrganization organization) {
            if (throwSqlStateOnInsert != null) {
                throw new PlatformRepositoryException("Injected insert error", null, throwSqlStateOnInsert);
            }
            byId.put(organization.id(), organization);
            return organization;
        }

        @Override
        public void updateStatus(UUID id, String status, Instant updatedAt) {
            StoredOrganization cur = byId.get(id);
            byId.put(id, new StoredOrganization(
                cur.id(), cur.slug(), cur.name(), status, cur.initialTimeZoneId(),
                cur.dbHost(), cur.dbPort(), cur.dbName(), cur.currentSchemaVersion(),
                cur.createdAt(), updatedAt, cur.archivedAt()
            ));
        }

        @Override
        public void updateSchemaVersion(UUID id, String schemaVersion, Instant updatedAt) {
            StoredOrganization cur = byId.get(id);
            byId.put(id, new StoredOrganization(
                cur.id(), cur.slug(), cur.name(), cur.status(), cur.initialTimeZoneId(),
                cur.dbHost(), cur.dbPort(), cur.dbName(), schemaVersion,
                cur.createdAt(), updatedAt, cur.archivedAt()
            ));
        }

        @Override
        public void markArchived(UUID id, Instant archivedAt) {
            StoredOrganization cur = byId.get(id);
            byId.put(id, new StoredOrganization(
                cur.id(), cur.slug(), cur.name(), "ARCHIVED", cur.initialTimeZoneId(),
                cur.dbHost(), cur.dbPort(), cur.dbName(), cur.currentSchemaVersion(),
                cur.createdAt(), archivedAt, archivedAt
            ));
        }
    }

    private static final class InMemoryProvisioningStepRepository extends ProvisioningStepRepository {

        private final Map<String, StoredProvisioningStep> store = new LinkedHashMap<>();

        @Override
        public void insertAll(List<StoredProvisioningStep> steps) {
            for (StoredProvisioningStep s : steps) {
                store.put(s.organizationId() + "|" + s.stepCode(), s);
            }
        }

        @Override
        public List<StoredProvisioningStep> findByOrganizationId(UUID organizationId) {
            return store.values().stream()
                .filter(s -> s.organizationId().equals(organizationId))
                .sorted(Comparator.comparingInt(StoredProvisioningStep::stepOrder))
                .toList();
        }

        @Override
        public Optional<StoredProvisioningStep> findByOrgAndCode(UUID organizationId, String stepCode) {
            return Optional.ofNullable(store.get(organizationId + "|" + stepCode));
        }

        @Override
        public void updateState(
            UUID organizationId,
            String stepCode,
            String status,
            int attemptCount,
            String lastErrorDetail,
            Instant startedAt,
            Instant completedAt
        ) {
            String key = organizationId + "|" + stepCode;
            StoredProvisioningStep cur = store.get(key);
            store.put(key, new StoredProvisioningStep(
                cur.id(), cur.organizationId(), cur.stepOrder(), cur.stepCode(),
                status, attemptCount, lastErrorDetail, startedAt, completedAt
            ));
        }

        private void dropStepsForOrg(UUID organizationId) {
            store.keySet().removeIf(k -> k.startsWith(organizationId + "|"));
        }
    }

    private static final class InMemoryPlatformAdminRepository extends PlatformAdminRepository {

        private final Map<UUID, StoredPlatformAdmin> byId = new LinkedHashMap<>();

        @Override
        public StoredPlatformAdmin insert(StoredPlatformAdmin admin) {
            byId.put(admin.id(), admin);
            return admin;
        }

        @Override
        public Optional<StoredPlatformAdmin> findByAddress(String adminAddress) {
            return byId.values().stream()
                .filter(a -> a.adminAddress().equalsIgnoreCase(adminAddress))
                .findFirst();
        }

        @Override
        public Optional<StoredPlatformAdmin> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        private void deactivate(UUID id) {
            StoredPlatformAdmin cur = byId.get(id);
            byId.put(id, new StoredPlatformAdmin(
                cur.id(), cur.adminAddress(), cur.displayName(), cur.credentialDigest(),
                "INACTIVE", cur.createdAt(), cur.updatedAt()
            ));
        }

        private void clearAll() {
            byId.clear();
        }
    }

    private static final class InMemoryPlatformAuditRepository extends PlatformAuditRepository {

        private final List<StoredPlatformAuditEntry> entries = new ArrayList<>();

        @Override
        public StoredPlatformAuditEntry insert(StoredPlatformAuditEntry entry) {
            entries.add(entry);
            return entry;
        }

        @Override
        public List<StoredPlatformAuditEntry> findPage(int limit, int offset) {
            List<StoredPlatformAuditEntry> sorted = entries.stream()
                .sorted(Comparator.comparing(StoredPlatformAuditEntry::occurredAt).reversed())
                .toList();
            int from = Math.min(offset, sorted.size());
            int to = Math.min(offset + limit, sorted.size());
            return List.copyOf(sorted.subList(from, to));
        }

        @Override
        public long countAll() {
            return entries.size();
        }
    }

    private static final class InMemoryOrgSettingsRepository extends OrgSettingsRepository {

        private Optional<StoredOrganizationSettings> singleton = Optional.empty();

        @Override
        public Optional<StoredOrganizationSettings> findSingleton() {
            return singleton;
        }

        @Override
        public StoredOrganizationSettings updateSingleton(StoredOrganizationSettings settings) {
            singleton = Optional.of(settings);
            return settings;
        }
    }

    private static final class InMemoryTenantDatabaseAdminRepository extends TenantDatabaseAdminRepository {

        private final AtomicInteger createDbCalls = new AtomicInteger();
        private final Set<String> dbs = new LinkedHashSet<>();
        private final InMemoryOrgSettingsRepository settingsRepo;

        private InMemoryTenantDatabaseAdminRepository(InMemoryOrgSettingsRepository settingsRepo) {
            this.settingsRepo = settingsRepo;
        }

        @Override
        public void createDatabaseIfMissing(String dbName) {
            createDbCalls.incrementAndGet();
            dbs.add(dbName);
        }

        @Override
        public String migrateTenantDatabase(String dbName) {
            return "10";
        }

        @Override
        public void seedTenantSettings(String dbName, StoredOrganizationSettings settings) {
            settingsRepo.singleton = Optional.of(settings);
        }

        @Override
        public void dropDatabaseIfExists(String dbName) {
            dbs.remove(dbName);
        }

        @Override
        public boolean databaseExists(String dbName) {
            return dbs.contains(dbName);
        }
    }
}
