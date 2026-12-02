package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.BlockOrigin;
import app.resourcehub.availability.business.structs.CreateTemporalBlockCommand;
import app.resourcehub.availability.business.structs.TemporalBlock;
import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.BlockConflictPreview;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ForcedBlockCancellationNotification;
import app.resourcehub.reservations.business.structs.ForcedManualBlockResult;
import app.resourcehub.reservations.business.structs.PreviewTemporalBlockCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceType;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.ResourceNature;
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
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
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

@DisplayName("TT-048 & TT-049 [PRU-03/04/05/09 / D-44] — Preview, Rechazo 400401 y Bloqueo Forzado ACID en PG 16+")
class ForcedManualBlockPostgresIT {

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
    private static final List<ForcedBlockCancellationNotification> NOTIFICATIONS = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void startPostgres() throws SQLException {
        NOTIFICATIONS.clear();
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
        XF.init(dbaApiDataSource, FIXED_CLOCK, null, null, null, null, NOTIFICATIONS::add);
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
    @DisplayName("PRU-03/04/05: preview (200/0), rechazo (409/400401), rollback ACID y confirmForce entero RN-RES-005")
    void shouldExecutePreviewConflict400401AcidRollbackAndForcedCancellationEndToEnd() throws SQLException {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext admin = new ActorContext(
            UUID.fromString("01966f00-0001-7000-8000-000000000001"),
            org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext client1 = new ActorContext(
            UUID.fromString("01966f00-0002-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext client2 = new ActorContext(
            UUID.fromString("01966f00-0003-7000-8000-000000000001"),
            org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );

        ResourceType roomType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("BLOCK_SUITE", "Pabellones D-44", "Pruebas D-44", ResourceNature.SPACE),
            "req-d44-type",
            FIXED_CLOCK
        ).data();

        CatalogResource pabellon = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "PAB-D44", "Pabellon D44", null, 1, false, false, null),
            "req-d44-pab",
            FIXED_CLOCK
        ).data();
        CatalogResource pistaA = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "PA-D44", "Pista A", null, 1, false, false, null, pabellon.id()),
            "req-d44-pa",
            FIXED_CLOCK
        ).data();
        CatalogResource pistaB = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "PB-D44", "Pista B", null, 1, false, false, null, pabellon.id()),
            "req-d44-pb",
            FIXED_CLOCK
        ).data();
        CatalogResource proyector = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "PROJ-D44", "Proyector", null, 1, false, false, null),
            "req-d44-proj",
            FIXED_CLOCK
        ).data();

        WeeklyScheduleEntry monday = new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null);
        for (UUID id : List.of(pabellon.id(), pistaA.id(), pistaB.id(), proyector.id())) {
            app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
                admin, id, List.of(monday), "req-sched-" + id, FIXED_CLOCK
            );
        }

        Instant s10 = Instant.parse("2026-11-30T09:00:00Z");
        Instant e11 = Instant.parse("2026-11-30T10:00:00Z");
        Instant s12 = Instant.parse("2026-11-30T11:00:00Z");
        Instant e13 = Instant.parse("2026-11-30T12:00:00Z");

        Reservation compRes = A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(pistaA.id(), s10, e11, 1),
                new ReservationLineRequest(proyector.id(), s12, e13, 1)
            ), null),
            orgContext,
            "req-d44-res-comp",
            FIXED_CLOCK
        ).data();
        Reservation sibRes = A.appReservations().createReservation(
            client2,
            new CreateReservationCommand(pistaB.id(), s10, e11, 1, null),
            orgContext,
            "req-d44-res-sib",
            FIXED_CLOCK
        ).data();

        // 1. ESC-01: POST .../blocks/preview sobre Pista A -> ResponseWrapper OK (code=0), solo compRes
        ResponseWrapper<BlockConflictPreview> prevResp = A.consoleReservations().previewBlockConflicts(
            admin,
            pistaA.id(),
            new PreviewTemporalBlockCommand(s10, e11),
            "req-d44-preview",
            FIXED_CLOCK
        );
        assertThat(prevResp.code()).isZero();
        assertThat(prevResp.requestId()).isEqualTo("req-d44-preview");
        assertThat(prevResp.errors()).isNull();
        assertThat(prevResp.data().conflictingCount()).isEqualTo(1);
        assertThat(prevResp.data().requiresForceConfirmation()).isTrue();
        assertThat(prevResp.data().conflictingReservations())
            .extracting(item -> item.reservationId())
            .containsExactly(compRes.id());

        // 2. ESC-02: POST .../blocks confirmForce=false -> COMP-GW 409/400401 + errors[] + Triple Asercion KO
        Throwable rejectErr = catchThrowable(() -> A.consoleReservations().createManualBlock(
            admin,
            pistaA.id(),
            new CreateTemporalBlockCommand(BlockOrigin.MANUAL, s10, e11, false, null, "Sin forzar"),
            "req-d44-reject-409",
            FIXED_CLOCK
        ));
        assertThat(rejectErr).isInstanceOf(ReservationsBusinessException.class);
        ReservationsBusinessException rbe = (ReservationsBusinessException) rejectErr;
        assertThat(rbe.getErrorCode()).isEqualTo(ErrorCode.AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT);
        GatewayResponse<Void> gw409 = app.resourcehub.gateway.api.A.edgeGateway().handleInternalProblem(
            new GatewayRequest(
                DEMO_HOST,
                "/api/v1/console/resources/" + pistaA.id() + "/blocks",
                "POST",
                Map.of("X-Request-Id", "req-d44-reject-409"),
                null
            ),
            A.consoleReservations().toInternalProblem(
                rbe,
                "/api/v1/console/resources/" + pistaA.id() + "/blocks",
                "req-d44-reject-409"
            )
        );
        assertThat(gw409.httpStatus()).isEqualTo(409);
        assertThat(gw409.body().code()).isEqualTo(400401);
        assertThat(gw409.body().data()).isNull();
        assertThat(gw409.body().errors()).hasSize(1);
        assertThat(gw409.body().errors().get(0).field()).isEqualTo("conflictingReservations[0]");
        assertThat(countTemporalBlocksForResource(pistaA.id())).isZero();
        assertThat(queryAuditOutcome("req-d44-reject-409")).containsExactly("REJECTED|AVAILABILITY_ACTIVE_RESERVATIONS_CONFLICT");

        // 3. ESC-04: Rollback ACID unico entre MOD-04 y MOD-05 ante fallo posterior a insertar temporal_block
        Throwable simulatedFail = catchThrowable(() -> app.resourcehub.reservations.repository.R.reservations()
            .executeManualBlockWithCanonicalLocks(
                pabellon.id(),
                List.of(pabellon.id(), pistaA.id(), pistaB.id()),
                s10,
                e11,
                true,
                "FORCED_MANUAL_BLOCK",
                FIXED_CLOCK.instant(),
                () -> app.resourcehub.availability.business.B.rules().registerBlock(
                    pabellon.id(), BlockOrigin.MAINTENANCE, s10, e11, true, null, "Fallo simulado", admin.userId()
                ),
                block -> {
                    throw new IllegalStateException("Simulated post-insert ACID abort");
                }
            )
        );
        assertThat(simulatedFail).isInstanceOf(IllegalStateException.class);
        assertThat(countTemporalBlocksForResource(pabellon.id())).isZero();
        assertThat(queryReservationStatus(compRes.id())).isEqualTo("CONFIRMED");

        // 4. ESC-03: POST .../blocks con confirmForce=true sobre Pabellon -> crea bloqueo, cancela ambas enteras
        ResponseWrapper<ForcedManualBlockResult> forcedResp = A.consoleReservations().createManualBlock(
            admin,
            pabellon.id(),
            new CreateTemporalBlockCommand(BlockOrigin.MAINTENANCE, s10, e11, true, null, "Fuga agua"),
            "req-d44-force-ok",
            FIXED_CLOCK
        );
        assertThat(forcedResp.code()).isZero();
        assertThat(forcedResp.data().cancelledReservationsCount()).isEqualTo(2);
        assertThat(forcedResp.data().cancelledReservationIds()).containsExactlyInAnyOrder(compRes.id(), sibRes.id());
        assertThat(forcedResp.data().notificationsEmitted()).isEqualTo(2);
        assertThat(NOTIFICATIONS).hasSize(2);

        UUID blockId = forcedResp.data().block().id();
        assertThat(countTemporalBlocksForResource(pabellon.id())).isEqualTo(1);
        assertThat(queryReservationStatus(compRes.id())).isEqualTo("CANCELLED");
        assertThat(queryReservationCausedByBlock(compRes.id())).isEqualTo(blockId);
        assertThat(queryLineStatuses(compRes.id())).containsExactly("RELEASED", "RELEASED");
        assertThat(queryReservationStatus(sibRes.id())).isEqualTo("CANCELLED");
        assertThat(queryLineStatuses(sibRes.id())).containsExactly("RELEASED");
        assertThat(queryHistoryCount(compRes.id(), "CANCELLED", "req-d44-force-ok")).isEqualTo(1);
        assertThat(queryAuditOutcome("req-d44-force-ok"))
            .containsExactly("ACCEPTED|null", "ACCEPTED|null");

        // 5. ESC-05: Proyector [12:00..13:00) se libero; Pista A [10:00..11:00) bloqueada (500403) hasta release
        Reservation rebookedProj = A.appReservations().createReservation(
            client2,
            new CreateReservationCommand(proyector.id(), s12, e13, 1, null),
            orgContext,
            "req-d44-rebook-proj",
            FIXED_CLOCK
        ).data();
        assertThat(rebookedProj.status()).isEqualTo(ReservationStatus.CONFIRMED);

        Throwable blockedBooking = catchThrowable(() -> A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(pistaA.id(), s10, e11, 1, null),
            orgContext,
            "req-d44-blocked-after",
            FIXED_CLOCK
        ));
        assertThat(blockedBooking).isInstanceOf(ReservationsBusinessException.class)
            .extracting(ex -> ((ReservationsBusinessException) ex).getErrorCode())
            .isEqualTo(ErrorCode.AVAILABILITY_RESOURCE_BLOCKED);

        ResponseWrapper<TemporalBlock> released = A.consoleReservations().releaseBlock(
            admin, blockId, "req-d44-release", FIXED_CLOCK
        );
        assertThat(released.code()).isZero();
        assertThat(released.data().active()).isFalse();

        Reservation afterRelease = A.appReservations().createReservation(
            client1,
            new CreateReservationCommand(pistaA.id(), s10, e11, 1, null),
            orgContext,
            "req-d44-after-release",
            FIXED_CLOCK
        ).data();
        assertThat(afterRelease.status()).isEqualTo(ReservationStatus.CONFIRMED);
    }

    @Test
    @DisplayName("PRU-09: Concurrencia real entre bloqueo forzado sobre raiz y 10 hilos reservando descendiente")
    void shouldSerializeConcurrentForcedBlockAndDescendantBookingsWithoutDeadlocks() throws Exception {
        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        ActorContext admin = new ActorContext(
            UUID.fromString("01966f00-0010-7000-8000-000000000001"),
            org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ResourceType type = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("RACE_D44", "Carrera D-44", null, ResourceNature.SPACE),
            "req-raced44-type",
            FIXED_CLOCK
        ).data();
        CatalogResource root = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(type.id(), "ROOT-D44", "Root D44", null, 1, false, false, null),
            "req-raced44-root",
            FIXED_CLOCK
        ).data();
        CatalogResource child = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(type.id(), "CHILD-D44", "Child D44", null, 1, false, false, null, root.id()),
            "req-raced44-child",
            FIXED_CLOCK
        ).data();
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin,
            child.id(),
            List.of(new WeeklyScheduleEntry(1, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null)),
            "req-raced44-sched",
            FIXED_CLOCK
        );

        Instant s15 = Instant.parse("2026-11-30T14:00:00Z");
        Instant e16 = Instant.parse("2026-11-30T15:00:00Z");

        ExecutorService pool = Executors.newFixedThreadPool(11);
        CountDownLatch ready = new CountDownLatch(11);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> futures = new java.util.ArrayList<>();

        futures.add(pool.submit(() -> {
            ready.countDown();
            go.await(5, TimeUnit.SECONDS);
            ResponseWrapper<ForcedManualBlockResult> res = A.consoleReservations().createManualBlock(
                admin,
                root.id(),
                new CreateTemporalBlockCommand(BlockOrigin.MANUAL, s15, e16, true, null, "Force concurrente"),
                "req-race-force",
                FIXED_CLOCK
            );
            return "BLOCKED:" + res.data().block().id();
        }));

        for (int i = 0; i < 10; i++) {
            final int idx = i;
            futures.add(pool.submit(() -> {
                ActorContext client = new ActorContext(
                    UUID.fromString("01966f01-000" + idx + "-7000-8000-000000000001"),
                    org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
                );
                ready.countDown();
                go.await(5, TimeUnit.SECONDS);
                try {
                    Reservation r = A.appReservations().createReservation(
                        client,
                        new CreateReservationCommand(child.id(), s15, e16, 1, null),
                        orgContext,
                        "req-race-book-" + idx,
                        FIXED_CLOCK
                    ).data();
                    return "RES:" + r.id();
                } catch (ReservationsBusinessException ex) {
                    return "ERR:" + ex.getErrorCode().name();
                }
            }));
        }
        assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
        go.countDown();

        int blockCount = 0;
        for (Future<String> future : futures) {
            String outcome = future.get(20, TimeUnit.SECONDS);
            assertThat(outcome).doesNotStartWith("ERR:INTERNAL");
            if (outcome.startsWith("BLOCKED:")) {
                blockCount++;
            }
        }
        pool.shutdownNow();
        assertThat(blockCount).isEqualTo(1);
        assertThat(countTemporalBlocksForResource(root.id())).isEqualTo(1);
        assertThat(countActiveLinesForResource(child.id())).isZero();
    }

    private static int countActiveLinesForResource(UUID resourceId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM reservations.reservation_line WHERE resource_id = ? AND status = 'ACTIVE'"
             )) {
            ps.setObject(1, resourceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static int countTemporalBlocksForResource(UUID resourceId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM availability.temporal_block WHERE resource_id = ? AND is_active = TRUE"
             )) {
            ps.setObject(1, resourceId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static String queryReservationStatus(UUID reservationId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT status FROM reservations.reservation WHERE id = ?"
             )) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getString(1);
            }
        }
    }

    private static UUID queryReservationCausedByBlock(UUID reservationId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT caused_by_block_id FROM reservations.reservation WHERE id = ?"
             )) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, UUID.class);
            }
        }
    }

    private static List<String> queryLineStatuses(UUID reservationId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT status FROM reservations.reservation_line WHERE reservation_id = ? ORDER BY line_number ASC"
             )) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> out = new java.util.ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
        }
    }

    private static int queryHistoryCount(UUID reservationId, String changeType, String correlationId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM traceability.reservation_history "
                     + "WHERE reservation_id = ? AND change_type = ? AND correlation_id = ?"
             )) {
            ps.setObject(1, reservationId);
            ps.setString(2, changeType);
            ps.setString(3, correlationId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static List<String> queryAuditOutcome(String correlationId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT outcome || '|' || COALESCE(violated_rule_or_policy_id, 'null') "
                     + "FROM traceability.audit_log WHERE correlation_id = ? ORDER BY occurred_at ASC, id ASC"
             )) {
            ps.setString(1, correlationId);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> out = new java.util.ArrayList<>();
                while (rs.next()) {
                    out.add(rs.getString(1));
                }
                return out;
            }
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
        throw new IllegalStateException("Unable to locate db/migration directory");
    }

    private static final class SimpleDriverDataSource implements DataSource {

        private final String url;
        private final String username;
        private final String password;

        private SimpleDriverDataSource(String url, String username, String password) {
            this.url = url;
            this.username = username;
            this.password = password;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(url, username, password);
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return DriverManager.getConnection(url, username, password);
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
            throw new SQLFeatureNotSupportedException("Not supported");
        }

        @Override
        public <T> T unwrap(Class<T> iface) throws SQLException {
            throw new SQLException("Cannot unwrap to " + iface);
        }

        @Override
        public boolean isWrapperFor(Class<?> iface) {
            return false;
        }
    }
}
