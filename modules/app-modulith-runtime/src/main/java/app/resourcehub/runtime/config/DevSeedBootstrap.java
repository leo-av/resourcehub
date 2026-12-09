package app.resourcehub.runtime.config;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.PatchConsoleUserCommand;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.access.repository.structs.StoredPersonalData;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.shared.business.structs.SharedDomainException;
import java.time.Clock;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
public class DevSeedBootstrap implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(DevSeedBootstrap.class);

    private final RuntimeProperties properties;
    private final Clock clock;

    public DevSeedBootstrap(RuntimeProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!properties.getDevSeed().isEnabled()) {
            LOG.info("Dev seed desactivado (RESOURCEHUB_DEV_SEED_ENABLED=false).");
            return;
        }
        String slug = properties.getDefaultTenantSlug();
        LOG.info("Ejecutando seed idempotente de desarrollo para plataforma y tenant '{}'...", slug);

        ensurePlatformAdmin();

        Organization org = app.resourcehub.platform.business.B.organization()
            .findBySlug(slug)
            .orElse(null);
        if (org == null) {
            LOG.warn("No se encontro la organizacion '{}' en platform_catalog.organization; se omite el seed de tenant.", slug);
            return;
        }

        String userPass = properties.getDevSeed().getTenantUserPassword();
        String domain = slug + ".es";

        UUID adminId = ensureUser(org.id(), UserRole.AD, "admin@" + domain, "Administrador Demo", userPass, null);
        ensureUser(org.id(), UserRole.MG, "mg@" + domain, "Gestor Demo", userPass, null);
        UUID proUserId = ensureUser(org.id(), UserRole.EM, "pro@" + domain, "Profesional Demo", userPass, null);
        ensureUser(org.id(), UserRole.US, "cliente@" + domain, "Cliente Demo", userPass, null);

        ActorContext seedAdmin = new ActorContext(
            adminId,
            org.id(),
            ActorType.USER,
            "AD",
            OperationalScope.AMB_03_MANAGEMENT,
            null,
            Set.of()
        );

        ResourceType spaceType = ensureResourceType(seedAdmin, "SPACE-MAIN", "Salas Principales", ResourceNature.SPACE);
        ResourceType personType = ensureResourceType(seedAdmin, "PERSON-PRO", "Especialistas", ResourceNature.PERSON);
        ResourceType equipType = ensureResourceType(seedAdmin, "EQUIP-KIT", "Equipamiento", ResourceNature.EQUIPMENT);

        CatalogResource mainRoom = ensureResource(
            seedAdmin,
            spaceType.id(),
            "SALA-PRINCIPAL",
            "Sala Principal Demo",
            "Sala de reuniones principal de " + org.name(),
            1,
            false,
            false,
            null
        );
        CatalogResource coworkRoom = ensureResource(
            seedAdmin,
            spaceType.id(),
            "COWORK-PLAZAS",
            "Zona Coworking (6 plazas)",
            "Espacio compartido con capacidad multiple",
            6,
            false,
            false,
            null
        );
        CatalogResource personResource = ensureResource(
            seedAdmin,
            personType.id(),
            "PRO-ESPECIALISTA",
            "Especialista Demo",
            "Agenda profesional vinculada a pro@" + domain,
            1,
            false,
            true,
            proUserId
        );
        CatalogResource kitResource = ensureResource(
            seedAdmin,
            equipType.id(),
            "KIT-PROYECTOR",
            "Kit Proyector 4K",
            "Equipo audiovisual reservable",
            1,
            false,
            false,
            null
        );

        ensureProUserLinkedToPerson(seedAdmin, proUserId, personResource.id());
        ensureDefaultSchedule(seedAdmin, mainRoom.id());
        ensureDefaultSchedule(seedAdmin, coworkRoom.id());
        ensureDefaultSchedule(seedAdmin, personResource.id());
        ensureDefaultSchedule(seedAdmin, kitResource.id());

        LOG.info(
            "Seed idempotente completado. Usuarios demo: PA={}, AD=admin@{}, MG=mg@{}, EM=pro@{}, US=cliente@{}",
            properties.getDevSeed().getPlatformAdminEmail(),
            domain,
            domain,
            domain,
            domain
        );
    }

    private void ensurePlatformAdmin() {
        try {
            app.resourcehub.platform.business.B.platformAuth().registerPlatformAdmin(
                properties.getDevSeed().getPlatformAdminEmail(),
                "Platform Admin Demo",
                properties.getDevSeed().getPlatformAdminPassword().toCharArray()
            );
        } catch (SharedDomainException ex) {
            if (ex.getErrorCode() != ErrorCode.ALREADY_EXISTS) {
                throw ex;
            }
        }
    }

    private UUID ensureUser(
        UUID orgId,
        UserRole role,
        String email,
        String fullName,
        String rawPassword,
        UUID linkedPersonResourceId
    ) {
        Optional<StoredPersonalData> existing = app.resourcehub.access.repository.R.personalData()
            .findByEmailIgnoreCase(email);
        if (existing.isPresent()) {
            return existing.get().userId();
        }
        return app.resourcehub.access.business.B.users().createConsoleUser(
            orgId,
            new CreateConsoleUserCommand(
                role,
                email,
                fullName,
                "+34600000000",
                rawPassword.toCharArray(),
                linkedPersonResourceId
            )
        ).id();
    }

    private void ensureProUserLinkedToPerson(ActorContext adminActor, UUID proUserId, UUID personResourceId) {
        try {
            var proUser = app.resourcehub.access.api.A.consoleUsers()
                .getUser(adminActor, proUserId, "seed-check-pro", clock)
                .data();
            if (proUser.linkedPersonResourceId() == null) {
                app.resourcehub.access.api.A.consoleUsers().patchUser(
                    adminActor,
                    proUserId,
                    new PatchConsoleUserCommand(null, null, personResourceId, false),
                    "seed-link-pro",
                    clock
                );
            }
        } catch (SharedDomainException ex) {
            LOG.debug("Vinculo PERSON ya existente o no requerido para {}: {}", proUserId, ex.getMessage());
        }
    }

    private ResourceType ensureResourceType(
        ActorContext actor,
        String code,
        String name,
        ResourceNature nature
    ) {
        Optional<ResourceType> existing = app.resourcehub.resources.business.B.resourceTypes().findByCode(code);
        if (existing.isPresent()) {
            return existing.get();
        }
        return app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            actor,
            new CreateResourceTypeCommand(code, name, name, nature),
            "seed-type-" + code,
            clock
        ).data();
    }

    private CatalogResource ensureResource(
        ActorContext actor,
        UUID typeId,
        String code,
        String name,
        String description,
        int capacity,
        boolean requiresApproval,
        boolean allowProfessionalApproval,
        UUID linkedUserId
    ) {
        Optional<CatalogResource> existing = app.resourcehub.resources.business.B.resources().findByCode(code);
        if (existing.isPresent()) {
            return existing.get();
        }
        return app.resourcehub.resources.api.A.consoleCatalog().createResource(
            actor,
            new CreateResourceCommand(
                typeId,
                code,
                name,
                description,
                capacity,
                requiresApproval,
                allowProfessionalApproval,
                linkedUserId,
                null
            ),
            "seed-res-" + code,
            clock
        ).data();
    }

    private void ensureDefaultSchedule(ActorContext actor, UUID resourceId) {
        var existing = app.resourcehub.availability.api.A.consoleAvailability()
            .listWeeklySchedules(actor, resourceId, "seed-sched-list", clock)
            .data();
        if (existing != null && !existing.isEmpty()) {
            return;
        }
        List<WeeklyScheduleEntry> weekdays = new ArrayList<>();
        for (int day = 1; day <= 5; day++) {
            weekdays.add(new WeeklyScheduleEntry(
                day,
                LocalTime.of(8, 0),
                LocalTime.of(20, 0),
                null,
                null
            ));
        }
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            actor,
            resourceId,
            weekdays,
            "seed-sched-put",
            clock
        );
    }
}
