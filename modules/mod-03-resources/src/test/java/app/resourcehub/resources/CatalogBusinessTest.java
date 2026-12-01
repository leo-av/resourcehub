package app.resourcehub.resources;

import app.resourcehub.resources.business.logic.instance.ResourceBusiness;
import app.resourcehub.resources.business.logic.instance.ResourceTypeBusiness;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.resources.business.structs.ResourcesBusinessException;
import app.resourcehub.resources.repository.logic.local.ResourceRepository;
import app.resourcehub.resources.repository.logic.local.ResourceTypeRepository;
import app.resourcehub.resources.repository.structs.StoredResource;
import app.resourcehub.resources.repository.structs.StoredResourceType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.ResourceNature;
import java.lang.reflect.Method;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TT-007 [PRU-01] — Reglas de negocio MOD-03 (ResourceTypeBusiness y ResourceBusiness CIC-02)")
class CatalogBusinessTest {

    private static final Instant FIXED_NOW = Instant.parse("2026-11-27T15:00:00Z");
    private static final Clock FIXED_CLOCK = Clock.fixed(FIXED_NOW, ZoneOffset.UTC);

    private InMemoryResourceTypeRepository resourceTypeRepository;
    private InMemoryResourceRepository resourceRepository;
    private ResourceTypeBusiness resourceTypeBusiness;
    private ResourceBusiness resourceBusiness;

    @BeforeEach
    void setUp() {
        resourceTypeRepository = new InMemoryResourceTypeRepository();
        resourceRepository = new InMemoryResourceRepository();
        resourceTypeBusiness = new ResourceTypeBusiness(resourceTypeRepository, FIXED_CLOCK);
        resourceBusiness = new ResourceBusiness(resourceRepository, resourceTypeRepository, FIXED_CLOCK);
    }

    @Test
    @DisplayName("D-10: Crea las 5 naturalezas canonicas y rechaza code duplicado con ALREADY_EXISTS")
    void shouldSupportFiveNaturesAndRejectDuplicateCodes() {
        for (ResourceNature nature : ResourceNature.values()) {
            ResourceType created = resourceTypeBusiness.createResourceType(
                "TYPE_" + nature.name(),
                "Tipo " + nature.name(),
                "Descripcion " + nature.name(),
                nature
            );
            assertThat(created.id().version()).isEqualTo(7);
            assertThat(created.nature()).isEqualTo(nature);
            assertThat(created.active()).isTrue();
        }
        assertThat(resourceTypeBusiness.listResourceTypes()).hasSize(5);

        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(
            "TYPE_SPACE",
            "Duplicado",
            null,
            ResourceNature.SPACE
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.ALREADY_EXISTS);
    }

    @Test
    @DisplayName("CIC-02 y D-3: Ciclo AVAILABLE <-> DISABLED, rechazo de transiciones invalidas y 0 borrado fisico")
    void shouldEnforceCic02LifecycleAndForbidPhysicalDeletion() {
        ResourceType roomType = resourceTypeBusiness.createResourceType(
            "MEETING_ROOM",
            "Sala de reuniones",
            "Espacio equipable",
            ResourceNature.SPACE
        );

        CatalogResource created = resourceBusiness.createSimpleResource(
            roomType.id(),
            "SALA-101",
            "Sala Norte 101",
            "Sala con pizarra",
            6,
            false,
            false,
            null
        );

        assertThat(created.status()).isEqualTo(ResourceStatus.AVAILABLE);
        assertThat(created.rootId()).isEqualTo(created.id());
        assertThat(created.parentId()).isNull();
        assertThat(created.depth()).isEqualTo((short) 1);
        assertThat(created.hierarchyPath()).startsWith("r_");

        CatalogResource disabled = resourceBusiness.disableResource(created.id());
        assertThat(disabled.status()).isEqualTo(ResourceStatus.DISABLED);

        assertThatThrownBy(() -> resourceBusiness.disableResource(created.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        CatalogResource reEnabled = resourceBusiness.enableResource(created.id());
        assertThat(reEnabled.status()).isEqualTo(ResourceStatus.AVAILABLE);

        assertThatThrownBy(() -> resourceBusiness.enableResource(created.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        List<String> repoMethods = Arrays.stream(ResourceRepository.class.getDeclaredMethods())
            .map(Method::getName)
            .toList();
        assertThat(repoMethods).noneMatch(name -> name.toLowerCase().contains("delete"));
        List<String> businessMethods = Arrays.stream(ResourceBusiness.class.getDeclaredMethods())
            .map(Method::getName)
            .toList();
        assertThat(businessMethods).noneMatch(name -> name.toLowerCase().contains("delete"));
    }

    @Test
    @DisplayName("Validaciones estructurales de capacidad y tipo de recurso inactivo (500301)")
    void shouldRejectInvalidCapacityAndInactiveResourceType() {
        ResourceType inactiveType = resourceTypeBusiness.createResourceType(
            "PROJ",
            "Proyector",
            null,
            ResourceNature.EQUIPMENT
        );
        resourceTypeBusiness.setActive(inactiveType.id(), false);

        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            inactiveType.id(),
            "PROJ-01",
            "Proyector Aula 1",
            null,
            1,
            false,
            false,
            null
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE);

        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            inactiveType.id(),
            "PROJ-02",
            "Proyector invalido",
            null,
            0,
            false,
            false,
            null
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
    }

    @Test
    @DisplayName("TT-008: Paginacion de catalogo, descriptor interno y transiciones via PATCH")
    void shouldPaginateCatalogReturnDescriptorAndValidateInputs() {
        assertThat(resourceBusiness.listPage(1, 10).totalItems()).isZero();
        assertThat(resourceBusiness.listPage(1, 10).totalPages()).isZero();

        assertThatThrownBy(() -> resourceBusiness.listPage(0, 10))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> resourceBusiness.listAvailablePage(1, 0))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> resourceBusiness.listAvailablePage(1, 101))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> resourceBusiness.getResourceDescriptor(UUID.randomUUID()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);

        ResourceType roomType = resourceTypeBusiness.createResourceType(
            "ROOM",
            "Sala",
            null,
            ResourceNature.SPACE
        );
        CatalogResource r1 = resourceBusiness.createSimpleResource(
            roomType.id(), "R-01", "Sala 1", null, 4, false, false, null
        );
        CatalogResource r2 = resourceBusiness.createSimpleResource(
            roomType.id(), "R-02", "Sala 2", null, 2, false, false, null
        );

        assertThat(resourceBusiness.getResourceDescriptor(r1.id()).code()).isEqualTo("R-01");
        assertThat(resourceBusiness.transitionStatus(r2.id(), ResourceStatus.DISABLED).status())
            .isEqualTo(ResourceStatus.DISABLED);
        assertThat(resourceBusiness.transitionStatus(r2.id(), ResourceStatus.AVAILABLE).status())
            .isEqualTo(ResourceStatus.AVAILABLE);
        assertThatThrownBy(() -> resourceBusiness.transitionStatus(r2.id(), null))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        resourceBusiness.disableResource(r2.id());
        assertThat(resourceBusiness.listPage(1, 1).totalPages()).isEqualTo(2);
        assertThat(resourceBusiness.listPage(2, 1).items()).extracting(CatalogResource::code).containsExactly("R-02");
        assertThat(resourceBusiness.listAvailablePage(1, 10).totalItems()).isEqualTo(1);
    }

    @Test
    @DisplayName("TT-023 [PRU-01 / D-10]: Filtrado por naturaleza y linkedUserId exclusivo de PERSON")
    void shouldFilterByFiveNaturesAndRestrictLinkedUserIdToPerson() {
        ResourceType spaceActive = resourceTypeBusiness.createResourceType(
            "SALAS_ACTIVE", "Salas Activas", null, ResourceNature.SPACE
        );
        ResourceType spaceInactive = resourceTypeBusiness.createResourceType(
            "SALAS_INACTIVE", "Salas Inactivas", null, ResourceNature.SPACE
        );
        resourceTypeBusiness.setActive(spaceInactive.id(), false);
        ResourceType personType = resourceTypeBusiness.createResourceType(
            "CONSULTORES", "Consultores", null, ResourceNature.PERSON
        );

        assertThat(resourceTypeBusiness.listResourceTypesByNature(ResourceNature.SPACE)).hasSize(2);
        assertThat(resourceTypeBusiness.listActiveResourceTypesByNature(ResourceNature.SPACE))
            .extracting(ResourceType::id)
            .containsExactly(spaceActive.id());
        assertThat(resourceTypeBusiness.listResourceTypesByNature(ResourceNature.PERSON)).hasSize(1);
        assertThat(resourceTypeBusiness.listActiveResourceTypesByNature(ResourceNature.GENERIC_OBJECT)).isEmpty();

        assertThatThrownBy(() -> resourceTypeBusiness.listResourceTypesByNature(null))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);
        assertThatThrownBy(() -> resourceTypeBusiness.listActiveResourceTypesByNature(null))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        UUID userId = UUID.fromString("01936c00-0000-7000-8000-000000000123");
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            spaceActive.id(), "S-LINKED", "Sala inválida", null, 1, false, false, userId
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        CatalogResource consultant = resourceBusiness.createSimpleResource(
            personType.id(), "MED-01", "Dra. Pérez", null, 1, false, false, userId
        );
        assertThat(consultant.linkedUserId()).isEqualTo(userId);
    }

    @Test
    @DisplayName("Cobertura completa de ramas de validación, búsqueda, paginación y errores SQL en MOD-03")
    void shouldCoverValidationAndErrorBranchesInResourceCatalogBusinesses() {
        assertThatThrownBy(() -> new ResourceTypeBusiness(null, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResourceTypeBusiness(resourceTypeRepository, null))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResourceBusiness(null, resourceTypeRepository, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResourceBusiness(resourceRepository, null, FIXED_CLOCK))
            .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ResourceBusiness(resourceRepository, resourceTypeRepository, null))
            .isInstanceOf(IllegalArgumentException.class);

        // Validaciones en ResourceTypeBusiness
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(" ", "N", null, ResourceNature.SPACE))
            .isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(
            "X".repeat(51), "N", null, ResourceNature.SPACE
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(
            "CODE", "N", "D".repeat(501), ResourceNature.SPACE
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType("CODE", "N", null, null))
            .isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.findById(null))
            .isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.findByCode(" "))
            .isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceTypeBusiness.setActive(UUID.randomUUID(), false))
            .isInstanceOf(ResourcesBusinessException.class);

        ResourceType type = resourceTypeBusiness.createResourceType("EQ", "Equipo", " ", ResourceNature.EQUIPMENT);
        assertThat(type.description()).isNull();
        assertThat(resourceTypeBusiness.findByCode("EQ")).isPresent();

        resourceTypeRepository.forcedSqlState = "23505";
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(
            "EQ2", "Equipo 2", null, ResourceNature.EQUIPMENT
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.ALREADY_EXISTS);
        resourceTypeRepository.forcedSqlState = "40001";
        assertThatThrownBy(() -> resourceTypeBusiness.createResourceType(
            "EQ3", "Equipo 3", null, ResourceNature.EQUIPMENT
        )).isInstanceOf(app.resourcehub.resources.repository.structs.ResourcesRepositoryException.class);
        resourceTypeRepository.forcedSqlState = null;

        // Validaciones en ResourceBusiness
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            null, "R1", "Rec 1", null, 1, false, false, null
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            type.id(), " ", "Rec 1", null, 1, false, false, null
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            type.id(), "X".repeat(51), "Rec 1", null, 1, false, false, null
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            type.id(), "R1", "Rec 1", "D".repeat(1001), 1, false, false, null
        )).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            UUID.randomUUID(), "R1", "Rec 1", null, 1, false, false, null
        )).isInstanceOf(ResourcesBusinessException.class);

        CatalogResource r1 = resourceBusiness.createSimpleResource(
            type.id(), "R-EQ-1", "Proyector", " ", 1, false, false, null
        );
        assertThat(r1.description()).isNull();
        assertThat(resourceBusiness.findByCode("R-EQ-1")).isPresent();
        assertThat(resourceBusiness.listAll()).hasSize(1);
        assertThat(resourceBusiness.listAvailable()).hasSize(1);
        assertThat(resourceBusiness.listPage(1, 10).totalItems()).isEqualTo(1L);

        assertThatThrownBy(() -> resourceBusiness.findById(null)).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.findByCode(" ")).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.getResourceDescriptor(UUID.randomUUID()))
            .isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.listPage(0, 10)).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.listPage(1, 0)).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.listPage(1, 101)).isInstanceOf(ResourcesBusinessException.class);
        assertThatThrownBy(() -> resourceBusiness.enableResource(r1.id()))
            .isInstanceOf(ResourcesBusinessException.class);
        resourceBusiness.disableResource(r1.id());
        assertThatThrownBy(() -> resourceBusiness.disableResource(r1.id()))
            .isInstanceOf(ResourcesBusinessException.class);

        resourceRepository.forcedSqlState = "23505";
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            type.id(), "R-EQ-2", "Proyector 2", null, 1, false, false, null
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.ALREADY_EXISTS);
        resourceRepository.forcedSqlState = "40001";
        assertThatThrownBy(() -> resourceBusiness.createSimpleResource(
            type.id(), "R-EQ-3", "Proyector 3", null, 1, false, false, null
        )).isInstanceOf(app.resourcehub.resources.repository.structs.ResourcesRepositoryException.class);
        resourceRepository.forcedSqlState = null;
    }

    @Test
    @DisplayName("TT-024 RN-ACC-003: deshabilita PERSON al inactivar usuario y bloquea reactivacion")
    void shouldSyncPersonResourceOnUserDisabledAndBlockReEnableWhileUserInactive() {
        ResourceType personType = resourceTypeBusiness.createResourceType(
            "PERSON_PHYSIO",
            "Fisioterapeuta",
            "Profesional sanitario",
            ResourceNature.PERSON
        );
        UUID activeUserId = UUID.fromString("01936a00-0010-7000-8000-000000000701");
        UUID inactiveUserId = UUID.fromString("01936a00-0010-7000-8000-000000000702");
        final boolean[] activeUserFlag = {true};

        ResourceBusiness syncBusiness = new ResourceBusiness(
            resourceRepository,
            resourceTypeRepository,
            FIXED_CLOCK,
            uid -> activeUserId.equals(uid) && activeUserFlag[0]
        );

        assertThatThrownBy(() -> syncBusiness.createSimpleResource(
            personType.id(),
            "PRO-INACTIVE",
            "Pro Inactivo",
            null,
            1,
            false,
            false,
            inactiveUserId
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        CatalogResource personResource = syncBusiness.createSimpleResource(
            personType.id(),
            "PRO-01",
            "Dra. Marina Soler",
            "Consulta 2",
            1,
            false,
            false,
            activeUserId
        );
        assertThat(personResource.status()).isEqualTo(ResourceStatus.AVAILABLE);

        // Al desactivar al usuario, RN-ACC-003 transiciona el recurso a DISABLED
        activeUserFlag[0] = false;
        syncBusiness.onUserPersonLinkDisabled(activeUserId, personResource.id());
        CatalogResource afterSync = syncBusiness.findById(personResource.id()).orElseThrow();
        assertThat(afterSync.status()).isEqualTo(ResourceStatus.DISABLED);

        // Re-ejecucion idempotente no falla si ya esta DISABLED
        syncBusiness.onUserPersonLinkDisabled(activeUserId, personResource.id());
        syncBusiness.onUserPersonLinkDisabled(null, null);

        // No permite reactivar a AVAILABLE mientras el usuario enlazado siga inactivo
        assertThatThrownBy(() -> syncBusiness.enableResource(personResource.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // Una vez reactivado el usuario, enableResource vuelve a AVAILABLE
        activeUserFlag[0] = true;
        CatalogResource reEnabled = syncBusiness.enableResource(personResource.id());
        assertThat(reEnabled.status()).isEqualTo(ResourceStatus.AVAILABLE);
    }

    @Test
    @DisplayName("TT-044 [PRU-01 / RN-CAT-003]: Actualizacion de capacity >= 1 y bloqueo por pico futuro comprometido (400502)")
    void shouldEnforceFuturePeakGuardWhenUpdatingCapacity() {
        ResourceType spaceType = resourceTypeBusiness.createResourceType(
            "WORKSHOP",
            "Aula Taller",
            "Multiplaza",
            ResourceNature.SPACE
        );
        int[] committedPeak = {6};
        ResourceBusiness capacityBusiness = new ResourceBusiness(
            resourceRepository,
            resourceTypeRepository,
            FIXED_CLOCK,
            userId -> true,
            (resourceId, fromInstant) -> committedPeak[0]
        );
        CatalogResource created = capacityBusiness.createSimpleResource(
            spaceType.id(),
            "AULA-10",
            "Aula Taller 10",
            null,
            10,
            false,
            false,
            null
        );

        // Permite rebajar exactamente hasta el pico comprometido (10 -> 6)
        CatalogResource reducedToPeak = capacityBusiness.updateCapacity(created.id(), 6);
        assertThat(reducedToPeak.capacity()).isEqualTo(6);

        // Rechaza rebajar por debajo del pico comprometido (6 -> 5 < 6) -> BOOKING_CAPACITY_EXCEEDED
        assertThatThrownBy(() -> capacityBusiness.updateCapacity(created.id(), 5))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CAPACITY_EXCEEDED);

        // Rechaza capacity < 1 -> VALIDATION_FAILED
        assertThatThrownBy(() -> capacityBusiness.updateCapacity(created.id(), 0))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.VALIDATION_FAILED);

        // Rechaza recurso inexistente -> NOT_FOUND
        assertThatThrownBy(() -> capacityBusiness.updateCapacity(UUID.randomUUID(), 4))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.NOT_FOUND);

        // Permite subir la capacidad (6 -> 12)
        CatalogResource enlarged = capacityBusiness.updateCapacity(created.id(), 12);
        assertThat(enlarged.capacity()).isEqualTo(12);
    }

    @Test
    @DisplayName("TT-046 [PRU-01 / RN-CAT-004]: Arbol ltree, max_resource_depth (500302), anti-ciclos (500303) y getHierarchyFamily")
    void tt046HierarchyTreeValidationDepthCyclesAndSubtreeReparenting() {
        ResourceType spaceType = resourceTypeBusiness.createResourceType(
            "SPORT",
            "Espacios Deportivos",
            "Arbol ltree",
            ResourceNature.SPACE
        );
        resourceBusiness.registerMaxResourceDepthSupplier(() -> 3);

        CatalogResource pabellon = resourceBusiness.createResource(
            spaceType.id(), "PAB-01", "Pabellon Central", null, 1, false, false, null, null
        );
        CatalogResource alaNorte = resourceBusiness.createResource(
            spaceType.id(), "ALA-N", "Ala Norte", null, 1, false, false, null, pabellon.id()
        );
        CatalogResource pistaA = resourceBusiness.createResource(
            spaceType.id(), "PISTA-A", "Pista A", null, 1, false, false, null, alaNorte.id()
        );
        CatalogResource pistaB = resourceBusiness.createResource(
            spaceType.id(), "PISTA-B", "Pista B", null, 1, false, false, null, alaNorte.id()
        );

        assertThat(pabellon.depth()).isEqualTo((short) 1);
        assertThat(pabellon.rootId()).isEqualTo(pabellon.id());
        assertThat(alaNorte.depth()).isEqualTo((short) 2);
        assertThat(alaNorte.rootId()).isEqualTo(pabellon.id());
        assertThat(alaNorte.hierarchyPath()).isEqualTo(pabellon.hierarchyPath() + ".r_" + alaNorte.id().toString().replace("-", ""));
        assertThat(pistaA.depth()).isEqualTo((short) 3);
        assertThat(pistaA.rootId()).isEqualTo(pabellon.id());

        // Nivel 4 excede max_resource_depth = 3 -> CATALOG_HIERARCHY_DEPTH_EXCEEDED (500302)
        assertThatThrownBy(() -> resourceBusiness.createResource(
            spaceType.id(), "SUB-4", "Subpista Nivel 4", null, 1, false, false, null, pistaA.id()
        ))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_HIERARCHY_DEPTH_EXCEEDED);

        // Familia de Ala Norte: ancestro = Pabellon; descendientes = {Pista-A, Pista-B}
        ResourceHierarchyFamily familyAla = resourceBusiness.getHierarchyFamily(alaNorte.id());
        assertThat(familyAla.target().id()).isEqualTo(alaNorte.id());
        assertThat(familyAla.ancestors()).extracting(CatalogResource::id).containsExactly(pabellon.id());
        assertThat(familyAla.descendants()).extracting(CatalogResource::id).containsExactlyInAnyOrder(pistaA.id(), pistaB.id());

        // Familia de Pista-A: ancestros = {Pabellon, Ala Norte}, 0 descendientes (excluye hermano Pista-B!)
        ResourceHierarchyFamily familyPistaA = resourceBusiness.getHierarchyFamily(pistaA.id());
        assertThat(familyPistaA.ancestors()).extracting(CatalogResource::id).containsExactly(pabellon.id(), alaNorte.id());
        assertThat(familyPistaA.descendants()).isEmpty();
        assertThat(familyPistaA.relatedIds()).doesNotContain(pistaB.id());

        // Anti-ciclo: auto-referencia y padre -> descendiente -> CATALOG_HIERARCHY_CYCLE_DETECTED (500303)
        assertThatThrownBy(() -> resourceBusiness.updateParent(pabellon.id(), pabellon.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_HIERARCHY_CYCLE_DETECTED);

        assertThatThrownBy(() -> resourceBusiness.updateParent(pabellon.id(), pistaA.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_HIERARCHY_CYCLE_DETECTED);

        // Mover subarbol AlaNorte (altura 2) bajo otro padre de profundidad 2 -> 2 + 2 = 4 > 3 -> 500302
        CatalogResource anexo = resourceBusiness.createResource(
            spaceType.id(), "ANEXO", "Anexo", null, 1, false, false, null, null
        );
        CatalogResource anexoPlanta = resourceBusiness.createResource(
            spaceType.id(), "ANEXO-P1", "Anexo P1", null, 1, false, false, null, anexo.id()
        );
        assertThatThrownBy(() -> resourceBusiness.updateParent(alaNorte.id(), anexoPlanta.id()))
            .isInstanceOf(ResourcesBusinessException.class)
            .extracting(ex -> ((ResourcesBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_HIERARCHY_DEPTH_EXCEEDED);

        // Desvincular AlaNorte (parentId = null) actualiza rootId y depth en AlaNorte (d=1) y sus hijos (d=2)
        CatalogResource detachedAla = resourceBusiness.updateParent(alaNorte.id(), null);
        assertThat(detachedAla.parentId()).isNull();
        assertThat(detachedAla.rootId()).isEqualTo(alaNorte.id());
        assertThat(detachedAla.depth()).isEqualTo((short) 1);
        CatalogResource refreshedPistaA = resourceBusiness.findById(pistaA.id()).orElseThrow();
        assertThat(refreshedPistaA.rootId()).isEqualTo(alaNorte.id());
        assertThat(refreshedPistaA.depth()).isEqualTo((short) 2);
        assertThat(refreshedPistaA.hierarchyPath()).startsWith(detachedAla.hierarchyPath() + ".");

        // Ahora anexoPlanta (d=2) si admite mover hoja pistaB? PistaB tiene altura 1 (2 + 1 = 3 <= 3 -> OK),
        // o AlaNorte (altura 2) bajo anexo (d=1) -> 1 + 2 = 3 <= 3 -> OK!
        CatalogResource movedAla = resourceBusiness.updateParent(alaNorte.id(), anexo.id());
        assertThat(movedAla.rootId()).isEqualTo(anexo.id());
        assertThat(movedAla.depth()).isEqualTo((short) 2);
        assertThat(resourceBusiness.findById(pistaA.id()).orElseThrow().rootId()).isEqualTo(anexo.id());
        assertThat(resourceBusiness.findById(pistaA.id()).orElseThrow().depth()).isEqualTo((short) 3);
    }

    private static final class InMemoryResourceTypeRepository extends ResourceTypeRepository {
        private final Map<UUID, StoredResourceType> byId = new LinkedHashMap<>();
        private String forcedSqlState;

        @Override
        public StoredResourceType insert(StoredResourceType resourceType) {
            if (forcedSqlState != null) {
                throw new app.resourcehub.resources.repository.structs.ResourcesRepositoryException(
                    "Forced SQL failure", null, forcedSqlState
                );
            }
            byId.put(resourceType.id(), resourceType);
            return resourceType;
        }

        @Override
        public Optional<StoredResourceType> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<StoredResourceType> findByCode(String code) {
            return byId.values().stream()
                .filter(rt -> rt.code().equalsIgnoreCase(code))
                .findFirst();
        }

        @Override
        public List<StoredResourceType> findAll() {
            return List.copyOf(byId.values());
        }

        @Override
        public StoredResourceType updateActive(UUID id, boolean active, Instant updatedAt) {
            StoredResourceType current = byId.get(id);
            StoredResourceType updated = new StoredResourceType(
                current.id(),
                current.code(),
                current.name(),
                current.description(),
                current.natureCode(),
                active,
                current.createdAt(),
                updatedAt
            );
            byId.put(id, updated);
            return updated;
        }
    }

    private static final class InMemoryResourceRepository extends ResourceRepository {
        private final Map<UUID, StoredResource> byId = new LinkedHashMap<>();
        private String forcedSqlState;

        @Override
        public StoredResource insert(StoredResource resource) {
            if (forcedSqlState != null) {
                throw new app.resourcehub.resources.repository.structs.ResourcesRepositoryException(
                    "Forced SQL failure", null, forcedSqlState
                );
            }
            byId.put(resource.id(), resource);
            return resource;
        }

        @Override
        public Optional<StoredResource> findById(UUID id) {
            return Optional.ofNullable(byId.get(id));
        }

        @Override
        public Optional<StoredResource> findByCode(String code) {
            return byId.values().stream()
                .filter(r -> r.code().equalsIgnoreCase(code))
                .findFirst();
        }

        @Override
        public List<StoredResource> findByLinkedUserId(UUID linkedUserId) {
            if (linkedUserId == null) {
                return List.of();
            }
            return byId.values().stream()
                .filter(r -> linkedUserId.equals(r.linkedUserId()))
                .toList();
        }

        @Override
        public List<StoredResource> findAll() {
            return List.copyOf(byId.values());
        }

        @Override
        public List<StoredResource> findByStatus(String status) {
            return byId.values().stream()
                .filter(r -> r.status().equals(status))
                .toList();
        }

        @Override
        public List<StoredResource> findPaged(String optionalStatus, int limit, int offset) {
            List<StoredResource> filtered = optionalStatus == null
                ? findAll()
                : findByStatus(optionalStatus);
            int from = Math.min(offset, filtered.size());
            int to = Math.min(from + limit, filtered.size());
            return filtered.subList(from, to);
        }

        @Override
        public long countByOptionalStatus(String optionalStatus) {
            return optionalStatus == null ? byId.size() : findByStatus(optionalStatus).size();
        }

        @Override
        public StoredResource updateStatus(UUID id, String status, Instant updatedAt) {
            StoredResource current = byId.get(id);
            StoredResource updated = new StoredResource(
                current.id(),
                current.resourceTypeId(),
                current.code(),
                current.name(),
                current.description(),
                status,
                current.capacity(),
                current.requiresApproval(),
                current.allowProfessionalApproval(),
                current.parentId(),
                current.rootId(),
                current.hierarchyPath(),
                current.depth(),
                current.linkedUserId(),
                current.createdAt(),
                updatedAt
            );
            byId.put(id, updated);
            return updated;
        }

        @Override
        public StoredResource updateCapacity(UUID id, int capacity, Instant updatedAt) {
            StoredResource current = byId.get(id);
            StoredResource updated = new StoredResource(
                current.id(),
                current.resourceTypeId(),
                current.code(),
                current.name(),
                current.description(),
                current.status(),
                capacity,
                current.requiresApproval(),
                current.allowProfessionalApproval(),
                current.parentId(),
                current.rootId(),
                current.hierarchyPath(),
                current.depth(),
                current.linkedUserId(),
                current.createdAt(),
                updatedAt
            );
            byId.put(id, updated);
            return updated;
        }

        @Override
        public List<StoredResource> findAncestors(String hierarchyPath, UUID excludeResourceId) {
            return byId.values().stream()
                .filter(r -> !r.id().equals(excludeResourceId)
                    && isAncestorOrEqual(r.hierarchyPath(), hierarchyPath))
                .sorted(Comparator.comparingInt(StoredResource::depth))
                .toList();
        }

        @Override
        public List<StoredResource> findDescendants(String hierarchyPath, UUID excludeResourceId) {
            return byId.values().stream()
                .filter(r -> !r.id().equals(excludeResourceId)
                    && isAncestorOrEqual(hierarchyPath, r.hierarchyPath()))
                .sorted(Comparator.comparingInt(StoredResource::depth)
                    .thenComparing(StoredResource::createdAt)
                    .thenComparing(StoredResource::id))
                .toList();
        }

        @Override
        public StoredResource updateHierarchySubtree(
            UUID targetId,
            UUID newParentId,
            UUID newRootId,
            String oldHierarchyPath,
            String newHierarchyPath,
            short oldDepth,
            short newDepth,
            Instant updatedAt
        ) {
            StoredResource currentTarget = byId.get(targetId);
            StoredResource updatedTarget = new StoredResource(
                currentTarget.id(), currentTarget.resourceTypeId(), currentTarget.code(), currentTarget.name(),
                currentTarget.description(), currentTarget.status(), currentTarget.capacity(),
                currentTarget.requiresApproval(), currentTarget.allowProfessionalApproval(),
                newParentId, newRootId, newHierarchyPath, newDepth,
                currentTarget.linkedUserId(), currentTarget.createdAt(), updatedAt
            );
            byId.put(targetId, updatedTarget);

            for (StoredResource item : List.copyOf(byId.values())) {
                if (!item.id().equals(targetId) && isAncestorOrEqual(oldHierarchyPath, item.hierarchyPath())) {
                    String suffix = item.hierarchyPath().substring(oldHierarchyPath.length());
                    short movedDepth = (short) (newDepth + (item.depth() - oldDepth));
                    StoredResource movedChild = new StoredResource(
                        item.id(), item.resourceTypeId(), item.code(), item.name(),
                        item.description(), item.status(), item.capacity(),
                        item.requiresApproval(), item.allowProfessionalApproval(),
                        item.parentId(), newRootId, newHierarchyPath + suffix, movedDepth,
                        item.linkedUserId(), item.createdAt(), updatedAt
                    );
                    byId.put(item.id(), movedChild);
                }
            }
            return updatedTarget;
        }

        private static boolean isAncestorOrEqual(String ancestorPath, String candidatePath) {
            return candidatePath.equals(ancestorPath) || candidatePath.startsWith(ancestorPath + ".");
        }
    }
}
