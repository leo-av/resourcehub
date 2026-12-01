package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.EffectiveAvailability;
import app.resourcehub.reservations.business.structs.ModifyReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.PatchResourceCommand;
import app.resourcehub.resources.business.structs.ResourceHierarchyFamily;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.resources.business.structs.ResourcesBusinessException;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
import app.resourcehub.shared.business.structs.TimeInterval;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLFeatureNotSupportedException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

@DisplayName("TT-046 & TT-047 [PRU-03/04/05/09 / RN-CAT-004 / AC-013] — Árbol ltree, contención y concurrencia root_id")
class HierarchyTreePostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final String DEMO_HOST = "resourcehub-demo.resourcehub.app";
    private static final Clock FIXED_CLOCK = Clock.fixed(Instant.parse("2026-11-27T18:30:00Z"), ZoneOffset.UTC);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;

    @BeforeAll
    static void startPostgres() throws SQLException {
        POSTGRES.start();
        provisionRoles();
        Flyway.configure()
            .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
            .locations("filesystem:" + resolveMigrationsDirectory().toAbsolutePath())
            .load()
            .migrate();

        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        app.resourcehub.platform.XF.init(dbaApiDataSource);
        app.resourcehub.gateway.XF.init(FIXED_CLOCK);
        app.resourcehub.access.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.resources.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.availability.XF.init(dbaApiDataSource, FIXED_CLOCK);
        app.resourcehub.traceability.XF.init(dbaApiDataSource, FIXED_CLOCK, actorIds -> Map.of());
        XF.init(dbaApiDataSource, FIXED_CLOCK);
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-03/04/05: Árbol ltree en PG, max_resource_depth (500302), anti-ciclos (500303) y contención bidireccional")
    void shouldPersistLtreeHierarchyEnforceDepthAndCyclesAndContainment() throws SQLException {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext manager = new ActorContext(
            UUID.fromString("01936f00-0001-7000-8000-000000000001"),
            org.id(), ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext client1 = new ActorContext(
            UUID.fromString("01936f00-0002-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext client2 = new ActorContext(
            UUID.fromString("01936f00-0003-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );

        ResourceType sportType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            manager,
            new CreateResourceTypeCommand("SPORT_ARBOL", "Polideportivo", "Jerarquia ltree", ResourceNature.SPACE),
            "req-tree-type",
            FIXED_CLOCK
        ).data();

        CatalogResource pabellon = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(sportType.id(), "PAB-CENTRAL", "Pabellon Central", "Raiz", 1, false, false, null),
            "req-tree-pab",
            FIXED_CLOCK
        ).data();
        CatalogResource alaNorte = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(
                sportType.id(), "ALA-NORTE", "Ala Norte", "Nivel 2", 1, false, false, null, pabellon.id()
            ),
            "req-tree-ala",
            FIXED_CLOCK
        ).data();
        CatalogResource pistaA = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(
                sportType.id(), "PISTA-A", "Pista A", "Nivel 3", 1, false, false, null, alaNorte.id()
            ),
            "req-tree-pa",
            FIXED_CLOCK
        ).data();
        CatalogResource pistaB = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(
                sportType.id(), "PISTA-B", "Pista B", "Nivel 3", 1, false, false, null, alaNorte.id()
            ),
            "req-tree-pb",
            FIXED_CLOCK
        ).data();

        // Verificar ltree y profundidad fisica en PostgreSQL
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT hierarchy_path::text, root_id, depth FROM resources.resource WHERE id = ?"
             )) {
            ps.setObject(1, pistaA.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getObject("root_id", UUID.class)).isEqualTo(pabellon.id());
                assertThat(rs.getShort("depth")).isEqualTo((short) 3);
                assertThat(rs.getString(1)).isEqualTo(
                    pabellon.hierarchyPath() + ".r_" + alaNorte.id().toString().replace("-", "")
                        + ".r_" + pistaA.id().toString().replace("-", "")
                );
            }
        }

        // Nivel 4 excede max_resource_depth=3 -> GW 422 / 500302
        Throwable depthErr = catchThrowable(() -> app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(
                sportType.id(), "SUB-4", "Subpista 4", null, 1, false, false, null, pistaA.id()
            ),
            "req-tree-depth4",
            FIXED_CLOCK
        ));
        assertThat(depthErr).isInstanceOf(ResourcesBusinessException.class);
        ResourcesBusinessException depthEx = (ResourcesBusinessException) depthErr;
        assertThat(depthEx.getErrorCode()).isEqualTo(ErrorCode.CATALOG_HIERARCHY_DEPTH_EXCEEDED);
        GatewayResponse<Void> gwDepth = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, "/api/v1/console/resources", "POST",
                Map.of("X-Request-Id", "req-tree-depth4"), null),
            app.resourcehub.resources.api.A.consoleCatalog().toInternalProblem(
                depthEx, "/api/v1/console/resources", "req-tree-depth4"
            )
        );
        assertThat(gwDepth.httpStatus()).isEqualTo(422);
        assertThat(gwDepth.body().code()).isEqualTo(500302);

        // Anti-ciclo en PG -> GW 422 / 500303
        Throwable cycleErr = catchThrowable(() -> app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager,
            pabellon.id(),
            new PatchResourceCommand(null, null, pistaA.id(), null),
            "req-tree-cycle",
            FIXED_CLOCK
        ));
        assertThat(cycleErr).isInstanceOf(ResourcesBusinessException.class);
        ResourcesBusinessException cycleEx = (ResourcesBusinessException) cycleErr;
        assertThat(cycleEx.getErrorCode()).isEqualTo(ErrorCode.CATALOG_HIERARCHY_CYCLE_DETECTED);
        GatewayResponse<Void> gwCycle = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, "/api/v1/console/resources/" + pabellon.id(), "PATCH",
                Map.of("X-Request-Id", "req-tree-cycle"), null),
            app.resourcehub.resources.api.A.consoleCatalog().toInternalProblem(
                cycleEx, "/api/v1/console/resources/" + pabellon.id(), "req-tree-cycle"
            )
        );
        assertThat(gwCycle.httpStatus()).isEqualTo(422);
        assertThat(gwCycle.body().code()).isEqualTo(500303);

        // Movilidad de subarbol en PG (clearParent=true -> depth 1, y re-anclar bajo pabellon -> depth 2 y hijos depth 3)
        CatalogResource detached = app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager,
            alaNorte.id(),
            new PatchResourceCommand(null, null, null, true),
            "req-tree-detach",
            FIXED_CLOCK
        ).data();
        assertThat(detached.parentId()).isNull();
        assertThat(detached.rootId()).isEqualTo(alaNorte.id());
        assertThat(detached.depth()).isEqualTo((short) 1);
        CatalogResource childAfterDetach = app.resourcehub.resources.business.B.resources()
            .getResourceDescriptor(pistaA.id());
        assertThat(childAfterDetach.rootId()).isEqualTo(alaNorte.id());
        assertThat(childAfterDetach.depth()).isEqualTo((short) 2);

        CatalogResource reattached = app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager,
            alaNorte.id(),
            new PatchResourceCommand(null, null, pabellon.id(), null),
            "req-tree-reattach",
            FIXED_CLOCK
        ).data();
        assertThat(reattached.parentId()).isEqualTo(pabellon.id());
        assertThat(reattached.rootId()).isEqualTo(pabellon.id());
        assertThat(reattached.depth()).isEqualTo((short) 2);
        ResourceHierarchyFamily familyAla = app.resourcehub.resources.api.A.consoleCatalog()
            .getHierarchyFamily(manager, alaNorte.id(), "req-tree-family", FIXED_CLOCK).data();
        assertThat(familyAla.ancestors()).extracting(CatalogResource::id).containsExactly(pabellon.id());
        assertThat(familyAla.descendants()).extracting(CatalogResource::id)
            .containsExactlyInAnyOrder(pistaA.id(), pistaB.id());

        // Configurar horarios Lunes 09:00..17:00 CET
        List<WeeklyScheduleEntry> mondayHours = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(17, 0), null, null)
        );
        for (UUID resId : List.of(pabellon.id(), alaNorte.id(), pistaA.id(), pistaB.id())) {
            app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
                manager, resId, mondayHours, "req-sched-" + resId, FIXED_CLOCK
            );
        }

        Instant s10 = Instant.parse("2026-11-30T09:00:00Z"); // 10:00 CET
        Instant e11 = Instant.parse("2026-11-30T10:00:00Z"); // 11:00 CET
        Instant s12 = Instant.parse("2026-11-30T11:00:00Z"); // 12:00 CET
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z"); // 13:00 CET
        Instant s13 = Instant.parse("2026-11-30T12:00:00Z"); // 13:00 CET
        Instant e14 = Instant.parse("2026-11-30T13:00:00Z"); // 14:00 CET
        Instant s14 = Instant.parse("2026-11-30T13:00:00Z"); // 14:00 CET
        Instant e15 = Instant.parse("2026-11-30T14:00:00Z"); // 15:00 CET

        // Reservar Pista-A en [10:00, 11:00)
        Reservation resA = A.appReservations().createReservation(
            client1, new CreateReservationCommand(pistaA.id(), s10, e11, 1, null),
            orgContext, "corr-tree-a", FIXED_CLOCK
        ).data();
        assertThat(resA.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(resA.lines().get(0).resourceRootId()).isEqualTo(pabellon.id());

        // EffectiveAvailability de Pabellon oculta [10:00, 11:00) pero Pista-B sigue libre
        EffectiveAvailability availPab = A.appReservations().getEffectiveAvailability(
            client1, pabellon.id(), s10, e11, orgContext, "req-avail-pab", FIXED_CLOCK
        ).data();
        assertThat(availPab.availableWindows()).isEmpty();
        EffectiveAvailability availPistaB = A.appReservations().getEffectiveAvailability(
            client1, pistaB.id(), s10, e11, orgContext, "req-avail-pb", FIXED_CLOCK
        ).data();
        assertThat(availPistaB.availableWindows()).containsExactly(new TimeInterval(s10, e11));

        // Intentar reservar Pabellon en [10:00, 11:00) -> Triple Asercion: GW 409/400501, BD intacta, audit REQUIRES_NEW
        Throwable parentConflict = catchThrowable(() -> A.appReservations().createReservation(
            client2, new CreateReservationCommand(pabellon.id(), s10, e11, 1, null),
            orgContext, "corr-tree-parent-conflict", FIXED_CLOCK
        ));
        assertThat(parentConflict).isInstanceOf(ReservationsBusinessException.class);
        ReservationsBusinessException parentConflictEx = (ReservationsBusinessException) parentConflict;
        assertThat(parentConflictEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
        GatewayResponse<Void> gwParentConflict = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations", "POST",
                Map.of("X-Request-Id", "corr-tree-parent-conflict"), null),
            A.appReservations().toInternalProblem(
                parentConflictEx, "/api/v1/app/reservations", "corr-tree-parent-conflict"
            )
        );
        assertThat(gwParentConflict.httpStatus()).isEqualTo(409);
        assertThat(gwParentConflict.body().code()).isEqualTo(400501);

        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM reservations.reservation_line WHERE resource_id = ? AND status = 'ACTIVE'"
             )) {
            ps.setObject(1, pabellon.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT outcome, rejection_category FROM traceability.audit_log WHERE correlation_id = ?"
             )) {
            ps.setString(1, "corr-tree-parent-conflict");
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString("outcome")).isEqualTo("REJECTED");
                assertThat(rs.getString("rejection_category")).isEqualTo("BOOKING_CONFLICT");
            }
        }

        // Reservar hermano Pista-B en [10:00, 11:00) triunfa (AC-013)
        Reservation resB = A.appReservations().createReservation(
            client2, new CreateReservationCommand(pistaB.id(), s10, e11, 1, null),
            orgContext, "corr-tree-b", FIXED_CLOCK
        ).data();
        assertThat(resB.status()).isEqualTo(ReservationStatus.CONFIRMED);

        // Reservar padre Pabellon [12:00, 13:00) -> bloquea hijo Pista-A y modificar padre hacia [10:00, 11:00) falla
        Reservation resPab = A.appReservations().createReservation(
            client1, new CreateReservationCommand(pabellon.id(), s12, e13, 1, null),
            orgContext, "corr-tree-pab", FIXED_CLOCK
        ).data();
        assertThat(resPab.status()).isEqualTo(ReservationStatus.CONFIRMED);

        Throwable childBlockedByParentRes = catchThrowable(() -> A.appReservations().createReservation(
            client2, new CreateReservationCommand(pistaA.id(), s12, e13, 1, null),
            orgContext, "corr-tree-child-conflict", FIXED_CLOCK
        ));
        assertThat(((ReservationsBusinessException) childBlockedByParentRes).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        Throwable modParentIntoBusyChild = catchThrowable(() -> A.appReservations().modifyReservation(
            client1, resPab.id(),
            new ModifyReservationCommand(List.of(new ReservationLineRequest(pabellon.id(), s10, e11, 1))),
            orgContext, "corr-tree-mod-fail", FIXED_CLOCK
        ));
        assertThat(((ReservationsBusinessException) modParentIntoBusyChild).getErrorCode())
            .isEqualTo(ErrorCode.BOOKING_CONFLICT);

        // Bloqueo temporal en padre [13:00, 14:00) -> hijo Pista-A rechazado con AVAILABILITY_RESOURCE_BLOCKED (500403)
        app.resourcehub.availability.api.A.consoleAvailability().createBlock(
            manager,
            pabellon.id(),
            new CreateTemporalBlockCommand(BlockOrigin.MAINTENANCE, s13, e14, false, null, "Limpieza Pabellon"),
            "req-tree-block",
            FIXED_CLOCK
        );
        Throwable blockedChild = catchThrowable(() -> A.appReservations().createReservation(
            client2, new CreateReservationCommand(pistaA.id(), s13, e14, 1, null),
            orgContext, "corr-tree-block-child", FIXED_CLOCK
        ));
        assertThat(((ReservationsBusinessException) blockedChild).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_RESOURCE_BLOCKED);

        // Padre DISABLED -> hijo Pista-B rechazado con CATALOG_RESOURCE_NOT_BOOKABLE (500301)
        app.resourcehub.resources.api.A.consoleCatalog().patchResource(
            manager, pabellon.id(), new PatchResourceCommand(null, ResourceStatus.DISABLED, null, null),
            "req-tree-disable-pab", FIXED_CLOCK
        );
        Throwable disabledChild = catchThrowable(() -> A.appReservations().createReservation(
            client2, new CreateReservationCommand(pistaB.id(), s14, e15, 1, null),
            orgContext, "corr-tree-disabled-child", FIXED_CLOCK
        ));
        assertThat(((ReservationsBusinessException) disabledChild).getErrorCode())
            .isEqualTo(ErrorCode.CATALOG_RESOURCE_NOT_BOOKABLE);
    }

    @Test
    @DisplayName("PRU-09: Concurrencia simultanea Padre vs Hijo y Hermano vs Hermano serializada por root_id")
    void shouldPreventParentChildOverlapsUnderConcurrentRootLock() throws Exception {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext manager = new ActorContext(
            UUID.fromString("01936f10-0001-7000-8000-000000000001"),
            org.id(), ActorType.USER, "MG", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );

        ResourceType type = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            manager,
            new CreateResourceTypeCommand("TREE_RACE", "Arbol Concurrencia", "Prueba PRU-09", ResourceNature.SPACE),
            "req-race-tree-type",
            FIXED_CLOCK
        ).data();
        CatalogResource parent = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(type.id(), "RACE-PAB", "Pabellon Race", null, 1, false, false, null),
            "req-race-pab",
            FIXED_CLOCK
        ).data();
        CatalogResource childA = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(type.id(), "RACE-A", "Pista Race A", null, 1, false, false, null, parent.id()),
            "req-race-ca",
            FIXED_CLOCK
        ).data();
        CatalogResource childB = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            manager,
            new CreateResourceCommand(type.id(), "RACE-B", "Pista Race B", null, 1, false, false, null, parent.id()),
            "req-race-cb",
            FIXED_CLOCK
        ).data();

        List<WeeklyScheduleEntry> mondayHours = List.of(
            new WeeklyScheduleEntry(1, LocalTime.of(9, 0), LocalTime.of(17, 0), null, null)
        );
        for (UUID id : List.of(parent.id(), childA.id(), childB.id())) {
            app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
                manager, id, mondayHours, "req-race-sched-" + id, FIXED_CLOCK
            );
        }

        // Carrera 1: 10 hilos piden Parent y 10 hilos piden ChildA en [14:00, 15:00) -> solo 1 ganador total
        Instant slotStart = Instant.parse("2026-11-30T13:00:00Z");
        Instant slotEnd = Instant.parse("2026-11-30T14:00:00Z");
        int threadCount = 20;
        CountDownLatch ready = new CountDownLatch(threadCount);
        CountDownLatch startGate = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>(threadCount);

        try (ExecutorService pool = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                final UUID targetId = (i % 2 == 0) ? parent.id() : childA.id();
                futures.add(pool.submit(() -> {
                    ActorContext client = new ActorContext(
                        UUID.fromString(String.format("01936f20-%04x-7000-8000-000000000001", idx + 1)),
                        org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                    String reqId = "req-tree-race-" + idx;
                    ready.countDown();
                    startGate.await();
                    try {
                        ResponseWrapper<Reservation> ok = A.appReservations().createReservation(
                            client, new CreateReservationCommand(targetId, slotStart, slotEnd, 1, null),
                            orgContext, reqId, FIXED_CLOCK
                        );
                        GatewayResponse<Reservation> gwOk = app.resourcehub.gateway.api.A.edgeGateway()
                            .handleResponse(
                                new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations",
                                    "POST", Map.of("X-Request-Id", reqId), null),
                                201,
                                ok
                            );
                        assertThat(gwOk.body().data().status()).isEqualTo(ReservationStatus.CONFIRMED);
                        return gwOk.httpStatus();
                    } catch (ReservationsBusinessException ex) {
                        GatewayResponse<Void> gwErr = app.resourcehub.gateway.api.A.edgeGateway()
                            .handleInternalProblem(
                                new GatewayRequest(DEMO_HOST, "/api/v1/app/reservations",
                                    "POST", Map.of("X-Request-Id", reqId), null),
                                A.appReservations().toInternalProblem(ex, "/api/v1/app/reservations", reqId)
                            );
                        assertThat(gwErr.body().code()).isEqualTo(400501);
                        return gwErr.httpStatus();
                    }
                }));
            }

            assertThat(ready.await(15, TimeUnit.SECONDS)).isTrue();
            startGate.countDown();

            int created201 = 0;
            int conflict409 = 0;
            for (Future<Integer> f : futures) {
                int status = f.get(30, TimeUnit.SECONDS);
                if (status == 201) {
                    created201++;
                } else if (status == 409) {
                    conflict409++;
                } else {
                    throw new AssertionError("Unexpected HTTP status during parent-child concurrency: " + status);
                }
            }
            assertThat(created201).isEqualTo(1);
            assertThat(conflict409).isEqualTo(19);
        }

        // Carrera 2: 10 hilos piden ChildA y 10 hilos piden ChildB en [15:00, 16:00) -> 2 ganadores (uno por hermano)
        Instant s15 = Instant.parse("2026-11-30T14:00:00Z");
        Instant e16 = Instant.parse("2026-11-30T15:00:00Z");
        CountDownLatch readySib = new CountDownLatch(threadCount);
        CountDownLatch startSib = new CountDownLatch(1);
        List<Future<Integer>> siblingFutures = new ArrayList<>(threadCount);

        try (ExecutorService pool = Executors.newFixedThreadPool(threadCount)) {
            for (int i = 0; i < threadCount; i++) {
                final int idx = i;
                final UUID targetId = (i % 2 == 0) ? childA.id() : childB.id();
                siblingFutures.add(pool.submit(() -> {
                    ActorContext client = new ActorContext(
                        UUID.fromString(String.format("01936f30-%04x-7000-8000-000000000001", idx + 1)),
                        org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                    String reqId = "req-sib-race-" + idx;
                    readySib.countDown();
                    startSib.await();
                    try {
                        ResponseWrapper<Reservation> ok = A.appReservations().createReservation(
                            client, new CreateReservationCommand(targetId, s15, e16, 1, null),
                            orgContext, reqId, FIXED_CLOCK
                        );
                        return ok.data().status() == ReservationStatus.CONFIRMED ? 201 : 500;
                    } catch (ReservationsBusinessException ex) {
                        assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
                        return 409;
                    }
                }));
            }

            assertThat(readySib.await(15, TimeUnit.SECONDS)).isTrue();
            startSib.countDown();

            int created201 = 0;
            int conflict409 = 0;
            for (Future<Integer> f : siblingFutures) {
                int status = f.get(30, TimeUnit.SECONDS);
                if (status == 201) {
                    created201++;
                } else if (status == 409) {
                    conflict409++;
                } else {
                    throw new AssertionError("Unexpected HTTP status during sibling concurrency: " + status);
                }
            }
            assertThat(created201).isEqualTo(2);
            assertThat(conflict409).isEqualTo(18);
        }
    }

    private static void provisionRoles() throws SQLException {
        try (Connection superConn = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()
        );
             Statement stmt = superConn.createStatement()) {
            stmt.execute("""
                DO $$
                BEGIN
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'admin') THEN
                        CREATE ROLE admin WITH LOGIN SUPERUSER PASSWORD 'admin_test_pass';
                    END IF;
                    IF NOT EXISTS (SELECT 1 FROM pg_catalog.pg_roles WHERE rolname = 'dba_api') THEN
                        CREATE ROLE dba_api WITH LOGIN PASSWORD 'dba_api_test_pass'
                            NOSUPERUSER NOCREATEDB NOCREATEROLE INHERIT NOREPLICATION NOBYPASSRLS;
                    END IF;
                END
                $$;
                """);
            stmt.execute("ALTER DATABASE resourcehub OWNER TO admin");
        }
    }

    private static Path resolveMigrationsDirectory() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve("db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new IllegalStateException("Could not locate db/migration");
    }

    private record SimpleDriverDataSource(String jdbcUrl, String username, String password) implements DataSource {
        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }

        @Override
        public Connection getConnection(String user, String pass) throws SQLException {
            return DriverManager.getConnection(jdbcUrl, user, pass);
        }

        @Override
        public PrintWriter getLogWriter() {
            return null;
        }

        @Override
        public void setLogWriter(PrintWriter out) {
        }

        @Override
        public void setLoginTimeout(int seconds) {
        }

        @Override
        public int getLoginTimeout() {
            return 0;
        }

        @Override
        public Logger getParentLogger() throws SQLFeatureNotSupportedException {
            throw new SQLFeatureNotSupportedException();
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("Not a wrapper");
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
