package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.CreateOrganizationCommand;
import app.resourcehub.platform.business.structs.InitialTenantAdminSeed;
import app.resourcehub.platform.business.structs.OrganizationStatus;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.PlatformOrganizationDetail;
import app.resourcehub.platform.business.structs.ProvisioningStepCode;
import app.resourcehub.platform.business.structs.ProvisioningStepStatus;
import app.resourcehub.platform.business.structs.ProvisioningStepView;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.ProvisioningStepRepository;
import app.resourcehub.platform.repository.logic.local.TenantDatabaseAdminRepository;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import app.resourcehub.platform.repository.structs.StoredProvisioningStep;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;

public class ProvisioningBusiness {

    private static final Pattern SLUG_PATTERN = Pattern.compile("^[a-z0-9-]{1,63}$");
    private static final String DEFAULT_CURRENCY = "EUR";
    private static final short DEFAULT_MAX_DEPTH = 3;
    private static final int DEFAULT_SERIES_HORIZON_DAYS = 365;
    private static final int DEFAULT_SERIES_MAX_OCCURRENCES = 52;
    private static final int DEFAULT_WAITLIST_MAX = 50;
    private static final int DEFAULT_WAITLIST_WINDOW_MINUTES = 15;
    private static final int DEFAULT_APPROVAL_WINDOW_HOURS = 24;
    private static final int DEFAULT_ATTENDANCE_WINDOW_HOURS = 48;

    private final OrganizationRepository organizationRepository;
    private final ProvisioningStepRepository stepRepository;
    private final TenantDatabaseAdminRepository tenantDbAdminRepository;
    private final PlatformAuditBusiness auditBusiness;
    private final Consumer<InitialTenantAdminSeed> initialAdminCreator;
    private final Consumer<ProvisioningStepCode> stepFailureHook;
    private final Clock clock;

    public ProvisioningBusiness(
        OrganizationRepository organizationRepository,
        ProvisioningStepRepository stepRepository,
        TenantDatabaseAdminRepository tenantDbAdminRepository,
        PlatformAuditBusiness auditBusiness,
        Consumer<InitialTenantAdminSeed> initialAdminCreator,
        Consumer<ProvisioningStepCode> stepFailureHook,
        Clock clock
    ) {
        if (organizationRepository == null || stepRepository == null || tenantDbAdminRepository == null) {
            throw new IllegalArgumentException("Provisioning repositories must not be null");
        }
        this.organizationRepository = organizationRepository;
        this.stepRepository = stepRepository;
        this.tenantDbAdminRepository = tenantDbAdminRepository;
        this.auditBusiness = auditBusiness;
        this.initialAdminCreator = initialAdminCreator;
        this.stepFailureHook = stepFailureHook;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public PlatformOrganizationDetail createAndProvision(
        ActorContext actor,
        CreateOrganizationCommand command,
        String correlationId
    ) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        validateCommand(command);

        String slug = command.slug().trim();
        if (organizationRepository.findBySlug(slug).isPresent()) {
            recordRejectedAudit(
                correlationId,
                actor.userId(),
                null,
                "ORG_PROVISION_CREATE",
                ErrorCode.ALREADY_EXISTS
            );
            throw new PlatformBusinessException(
                ErrorCode.ALREADY_EXISTS,
                "Organization slug already exists: " + slug
            );
        }

        Instant now = clock.instant();
        UUID orgId = UuidV7Utils.generate();
        String dbName = buildDatabaseName(slug);
        String dbHost = (command.dbHost() == null || command.dbHost().isBlank())
            ? "localhost"
            : command.dbHost().trim();
        int dbPort = command.dbPort() != null ? command.dbPort() : 5432;

        StoredOrganization created = new StoredOrganization(
            orgId,
            slug,
            command.name().trim(),
            OrganizationStatus.PROVISIONING.name(),
            command.initialTimeZoneId().trim(),
            dbHost,
            dbPort,
            dbName,
            "1",
            now,
            now,
            null
        );
        try {
            organizationRepository.insert(created);
        } catch (PlatformRepositoryException ex) {
            if ("23505".equals(ex.getSqlState())) {
                throw new PlatformBusinessException(ErrorCode.ALREADY_EXISTS, "Organization already exists");
            }
            throw ex;
        }

        List<StoredProvisioningStep> initialSteps = new ArrayList<>();
        for (ProvisioningStepCode stepCode : ProvisioningStepCode.values()) {
            boolean isRegister = stepCode == ProvisioningStepCode.REGISTER;
            initialSteps.add(new StoredProvisioningStep(
                UuidV7Utils.generate(),
                orgId,
                stepCode.order(),
                stepCode.name(),
                isRegister ? ProvisioningStepStatus.COMPLETED.name() : ProvisioningStepStatus.PENDING.name(),
                isRegister ? 1 : 0,
                null,
                isRegister ? now : null,
                isRegister ? now : null
            ));
        }
        stepRepository.insertAll(initialSteps);
        return executeRemainingSteps(actor, orgId, command, correlationId);
    }

    public PlatformOrganizationDetail resumeProvisioning(
        ActorContext actor,
        UUID organizationId,
        CreateOrganizationCommand adminSeedOverride,
        String correlationId
    ) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        if (organizationId == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        StoredOrganization org = organizationRepository.findById(organizationId)
            .orElseThrow(() -> new PlatformBusinessException(ErrorCode.NOT_FOUND, "Organization not found"));
        if (!OrganizationStatus.PROVISIONING.name().equals(org.status())) {
            recordRejectedAudit(
                correlationId,
                actor.userId(),
                organizationId,
                "ORG_PROVISION_RESUME",
                ErrorCode.TRANSITION_NOT_ALLOWED
            );
            throw new PlatformBusinessException(
                ErrorCode.TRANSITION_NOT_ALLOWED,
                "Organization must be in PROVISIONING status to resume"
            );
        }
        return executeRemainingSteps(actor, organizationId, adminSeedOverride, correlationId);
    }

    public PlatformOrganizationDetail getOrganizationDetail(ActorContext actor, UUID organizationId) {
        PlatformAuditBusiness.assertPlatformAdmin(actor);
        if (organizationId == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        StoredOrganization org = organizationRepository.findById(organizationId)
            .orElseThrow(() -> new PlatformBusinessException(ErrorCode.NOT_FOUND, "Organization not found"));
        return buildDetail(org);
    }

    private PlatformOrganizationDetail executeRemainingSteps(
        ActorContext actor,
        UUID orgId,
        CreateOrganizationCommand command,
        String correlationId
    ) {
        for (ProvisioningStepCode stepCode : ProvisioningStepCode.values()) {
            StoredProvisioningStep currentStep = stepRepository.findByOrgAndCode(orgId, stepCode.name())
                .orElseThrow(() -> new PlatformBusinessException(
                    ErrorCode.INTERNAL_ERROR,
                    "Missing provisioning step " + stepCode
                ));
            if (ProvisioningStepStatus.COMPLETED.name().equals(currentStep.status())) {
                continue;
            }
            int nextAttempt = currentStep.attemptCount() + 1;
            Instant stepStart = clock.instant();
            stepRepository.updateState(
                orgId,
                stepCode.name(),
                ProvisioningStepStatus.IN_PROGRESS.name(),
                nextAttempt,
                null,
                stepStart,
                null
            );
            try {
                if (stepFailureHook != null) {
                    stepFailureHook.accept(stepCode);
                }
                StoredOrganization org = organizationRepository.findById(orgId).orElseThrow();
                runSingleStep(stepCode, org, command);
                stepRepository.updateState(
                    orgId,
                    stepCode.name(),
                    ProvisioningStepStatus.COMPLETED.name(),
                    nextAttempt,
                    null,
                    stepStart,
                    clock.instant()
                );
            } catch (RuntimeException ex) {
                String message = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                stepRepository.updateState(
                    orgId,
                    stepCode.name(),
                    ProvisioningStepStatus.FAILED.name(),
                    nextAttempt,
                    message,
                    stepStart,
                    null
                );
                recordRejectedAudit(
                    correlationId,
                    actor.userId(),
                    orgId,
                    "ORG_PROVISION_" + stepCode.name(),
                    ErrorCode.INTERNAL_ERROR
                );
                throw new PlatformBusinessException(
                    ErrorCode.INTERNAL_ERROR,
                    "Provisioning failed at step " + stepCode.name() + ": " + message
                );
            }
        }
        recordAcceptedAudit(correlationId, actor.userId(), orgId, "ORG_PROVISION_COMPLETE");
        return buildDetail(organizationRepository.findById(orgId).orElseThrow());
    }

    private void runSingleStep(
        ProvisioningStepCode stepCode,
        StoredOrganization org,
        CreateOrganizationCommand command
    ) {
        if (stepCode == ProvisioningStepCode.CREATE_DATABASE) {
            tenantDbAdminRepository.createDatabaseIfMissing(org.dbName());
            return;
        }
        if (stepCode == ProvisioningStepCode.MIGRATE) {
            String schemaVersion = tenantDbAdminRepository.migrateTenantDatabase(org.dbName());
            organizationRepository.updateSchemaVersion(org.id(), schemaVersion, clock.instant());
            return;
        }
        if (stepCode == ProvisioningStepCode.SEED) {
            tenantDbAdminRepository.seedTenantSettings(
                org.dbName(),
                new StoredOrganizationSettings(
                    true,
                    org.id(),
                    org.initialTimeZoneId(),
                    DEFAULT_CURRENCY,
                    DEFAULT_MAX_DEPTH,
                    DEFAULT_SERIES_HORIZON_DAYS,
                    DEFAULT_SERIES_MAX_OCCURRENCES,
                    DEFAULT_WAITLIST_MAX,
                    DEFAULT_WAITLIST_WINDOW_MINUTES,
                    DEFAULT_APPROVAL_WINDOW_HOURS,
                    DEFAULT_ATTENDANCE_WINDOW_HOURS,
                    false,
                    clock.instant()
                )
            );
            return;
        }
        if (stepCode == ProvisioningStepCode.CREATE_ADMIN) {
            if (initialAdminCreator != null && command != null) {
                initialAdminCreator.accept(new InitialTenantAdminSeed(
                    OrganizationBusiness.mapStoredToDomain(org),
                    command.initialAdminAddress(),
                    command.initialAdminDisplayName(),
                    command.initialAdminSecret()
                ));
            }
            return;
        }
        if (stepCode == ProvisioningStepCode.ACTIVATE) {
            organizationRepository.updateStatus(org.id(), OrganizationStatus.ACTIVE.name(), clock.instant());
        }
    }

    private PlatformOrganizationDetail buildDetail(StoredOrganization stored) {
        List<ProvisioningStepView> steps = stepRepository.findByOrganizationId(stored.id()).stream()
            .map(ProvisioningBusiness::mapStep)
            .toList();
        return new PlatformOrganizationDetail(OrganizationBusiness.mapStoredToDomain(stored), steps);
    }

    private void recordAcceptedAudit(String correlationId, UUID adminId, UUID orgId, String opCode) {
        if (auditBusiness != null) {
            auditBusiness.record(correlationId, adminId, orgId, opCode, "ACCEPTED", null, "{}");
        }
    }

    private void recordRejectedAudit(
        String correlationId,
        UUID adminId,
        UUID orgId,
        String opCode,
        ErrorCode errorCode
    ) {
        if (auditBusiness != null) {
            auditBusiness.record(correlationId, adminId, orgId, opCode, "REJECTED", errorCode.name(), "{}");
        }
    }

    private static void validateCommand(CreateOrganizationCommand command) {
        if (command == null
            || command.slug() == null
            || !SLUG_PATTERN.matcher(command.slug().trim()).matches()) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "slug must match ^[a-z0-9-]{1,63}$"
            );
        }
        if (command.name() == null || command.name().trim().length() < 2) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Organization name must have at least 2 characters"
            );
        }
        if (command.initialTimeZoneId() == null || command.initialTimeZoneId().isBlank()) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "initialTimeZoneId must not be blank");
        }
        try {
            ZoneId.of(command.initialTimeZoneId().trim());
        } catch (RuntimeException ex) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Invalid IANA time zone: " + command.initialTimeZoneId()
            );
        }
        if (command.initialAdminAddress() == null || command.initialAdminAddress().isBlank()
            || command.initialAdminDisplayName() == null || command.initialAdminDisplayName().isBlank()
            || command.initialAdminSecret() == null || command.initialAdminSecret().length == 0) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Initial administrator account fields are mandatory"
            );
        }
    }

    public static String buildDatabaseName(String slug) {
        String normalized = slug.replace('-', '_');
        String candidate = "resourcehub_org_" + normalized + "_db";
        return candidate.length() <= 63 ? candidate : candidate.substring(0, 63);
    }

    private static ProvisioningStepView mapStep(StoredProvisioningStep stored) {
        return new ProvisioningStepView(
            stored.id(),
            stored.organizationId(),
            stored.stepOrder(),
            ProvisioningStepCode.valueOf(stored.stepCode()),
            ProvisioningStepStatus.valueOf(stored.status()),
            stored.attemptCount(),
            stored.lastErrorDetail(),
            stored.startedAt(),
            stored.completedAt()
        );
    }
}
