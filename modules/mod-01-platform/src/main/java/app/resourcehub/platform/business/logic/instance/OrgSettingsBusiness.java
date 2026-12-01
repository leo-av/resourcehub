package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.OrganizationSettings;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.UpdateOrganizationSettingsCommand;
import app.resourcehub.platform.repository.logic.local.OrgSettingsRepository;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

public class OrgSettingsBusiness {

    private static final Pattern CURRENCY_PATTERN = Pattern.compile("^[A-Z]{3}$");

    private final OrgSettingsRepository orgSettingsRepository;
    private final Clock clock;

    public OrgSettingsBusiness(OrgSettingsRepository orgSettingsRepository) {
        this(orgSettingsRepository, Clock.systemUTC());
    }

    public OrgSettingsBusiness(OrgSettingsRepository orgSettingsRepository, Clock clock) {
        if (orgSettingsRepository == null) {
            throw new IllegalArgumentException("orgSettingsRepository must not be null");
        }
        this.orgSettingsRepository = orgSettingsRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public Optional<OrganizationSettings> findCurrentOrgSettings() {
        return orgSettingsRepository.findSingleton().map(OrgSettingsBusiness::mapToDomain);
    }

    public OrganizationSettings getOrgSettings(UUID organizationId) {
        if (organizationId == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        StoredOrganizationSettings stored = orgSettingsRepository.findSingleton()
            .orElseThrow(() -> new PlatformBusinessException(
                ErrorCode.NOT_FOUND,
                "Organization settings singleton not found"
            ));
        if (!stored.organizationId().equals(organizationId)) {
            throw new PlatformBusinessException(
                ErrorCode.NOT_FOUND,
                "Organization settings not found for organization"
            );
        }
        return mapToDomain(stored);
    }

    public OrganizationSettings getOrgSettings(ActorContext actor, UUID organizationId) {
        assertConsoleActor(actor, organizationId, false);
        return getOrgSettings(organizationId);
    }

    public OrganizationSettings updateOrgSettings(
        ActorContext actor,
        UUID organizationId,
        UpdateOrganizationSettingsCommand command
    ) {
        assertConsoleActor(actor, organizationId, true);
        validateCommand(command);
        getOrgSettings(organizationId);

        StoredOrganizationSettings updated = new StoredOrganizationSettings(
            true,
            organizationId,
            command.timeZoneId().trim(),
            command.defaultCurrencyCode().trim(),
            command.maxResourceDepth(),
            command.seriesMaxHorizonDays(),
            command.seriesMaxOccurrences(),
            command.waitlistMaxEntries(),
            command.waitlistOfferWindowMinutes(),
            command.approvalExpirationWindowHours(),
            command.attendanceAutoCompleteWindowHours(),
            command.allowStandardUserSpaceBooking(),
            clock.instant()
        );
        return mapToDomain(orgSettingsRepository.updateSingleton(updated));
    }

    private static void assertConsoleActor(ActorContext actor, UUID organizationId, boolean adminOnly) {
        if (actor == null) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        if (actor.operationalScope() != OperationalScope.AMB_03_MANAGEMENT) {
            throw new PlatformBusinessException(
                ErrorCode.SCOPE_VIOLATION,
                "Organization settings require AMB_03_MANAGEMENT scope"
            );
        }
        if (!"AD".equals(actor.actorRole()) && !"MG".equals(actor.actorRole())) {
            throw new PlatformBusinessException(
                ErrorCode.NO_PERMISSION,
                "Console role AD or MG is required"
            );
        }
        if (adminOnly && !"AD".equals(actor.actorRole())) {
            throw new PlatformBusinessException(
                ErrorCode.NO_PERMISSION,
                "Updating organization settings requires AD role"
            );
        }
        if (organizationId == null) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "organizationId must not be null");
        }
        if (actor.organizationId() == null || !actor.organizationId().equals(organizationId)) {
            throw new PlatformBusinessException(
                ErrorCode.NOT_FOUND,
                "Organization settings not found for actor organization"
            );
        }
    }

    private static void validateCommand(UpdateOrganizationSettingsCommand command) {
        if (command == null || command.timeZoneId() == null || command.timeZoneId().isBlank()) {
            throw new PlatformBusinessException(ErrorCode.VALIDATION_FAILED, "timeZoneId is mandatory");
        }
        try {
            ZoneId.of(command.timeZoneId().trim());
        } catch (RuntimeException ex) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Invalid IANA timeZoneId: " + command.timeZoneId()
            );
        }
        if (command.defaultCurrencyCode() == null
            || !CURRENCY_PATTERN.matcher(command.defaultCurrencyCode().trim()).matches()) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "defaultCurrencyCode must match ^[A-Z]{3}$"
            );
        }
        if (command.maxResourceDepth() < 1 || command.maxResourceDepth() > 10
            || command.seriesMaxHorizonDays() < 1 || command.seriesMaxHorizonDays() > 1825
            || command.seriesMaxOccurrences() < 1 || command.seriesMaxOccurrences() > 500
            || command.waitlistMaxEntries() < 1 || command.waitlistMaxEntries() > 1000
            || command.waitlistOfferWindowMinutes() < 1
            || command.approvalExpirationWindowHours() < 1
            || command.attendanceAutoCompleteWindowHours() < 1) {
            throw new PlatformBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Organization settings contain out-of-range operational parameters"
            );
        }
    }

    private static OrganizationSettings mapToDomain(StoredOrganizationSettings stored) {
        return new OrganizationSettings(
            stored.singletonKey(),
            stored.organizationId(),
            stored.timeZoneId(),
            stored.defaultCurrencyCode(),
            stored.maxResourceDepth(),
            stored.seriesMaxHorizonDays(),
            stored.seriesMaxOccurrences(),
            stored.waitlistMaxEntries(),
            stored.waitlistOfferWindowMinutes(),
            stored.approvalExpirationWindowHours(),
            stored.attendanceAutoCompleteWindowHours(),
            stored.allowStandardUserSpaceBooking(),
            stored.updatedAt()
        );
    }
}
