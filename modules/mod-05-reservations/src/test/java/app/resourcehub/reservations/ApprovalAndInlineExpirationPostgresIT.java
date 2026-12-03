package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.ApprovalDecision;
import app.resourcehub.reservations.business.structs.ApprovalDecisionType;
import app.resourcehub.reservations.business.structs.ApproveReservationCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.RejectReservationCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.CreateResourceCommand;
import app.resourcehub.resources.business.structs.CreateResourceTypeCommand;
import app.resourcehub.resources.business.structs.ResourceType;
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
import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-055 & TT-056 [PRU-03 / PRU-06 / AC-014] — Aprobaciones V13 y Expiración Síncrona en Línea PG 16+")
class ApprovalAndInlineExpirationPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Instant T0 = Instant.parse("2026-12-03T08:00:00Z");

    private static final MutableClock TEST_CLOCK = new MutableClock(T0);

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
        app.resourcehub.access.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.resources.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.availability.XF.init(dbaApiDataSource, TEST_CLOCK);
        app.resourcehub.traceability.XF.init(dbaApiDataSource, TEST_CLOCK, actorIds -> Map.of());
        app.resourcehub.events.XF.init(dbaApiDataSource, TEST_CLOCK, null, null, null);
        XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            null,
            null,
            null,
            null,
            null,
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(app.resourcehub.platform.business.structs.OrganizationSettings::approvalExpirationWindowHours)
                .orElse(24)
        );
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.events.XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.platform.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-03/06 AC-014: V13, creación PENDING, aprobación/rechazo PG, y expiración en línea a expires_at + 1ms sin error GiST")
    void shouldPersistV13ApprovalsAndExpirePendingInlineUnderCanonicalLockWithoutGistConflict() throws SQLException {
        // 1. Verificar tabla V13 reservations.approval_decision (7 columnas, 0 PII)
        List<String> decisionCols = new ArrayList<>();
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT column_name FROM information_schema.columns "
                     + "WHERE table_schema = 'reservations' AND table_name = 'approval_decision' "
                     + "ORDER BY ordinal_position")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    decisionCols.add(rs.getString(1));
                }
            }
        }
        assertThat(decisionCols).containsExactly(
            "id", "reservation_id", "approver_user_id", "approver_scope", "decision", "reason", "decided_at"
        );

        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        UUID adminId = UUID.fromString("01967000-0001-7000-8000-000000000001");
        UUID profUserId = UUID.fromString("01967000-0002-7000-8000-000000000001");
        UUID u1Id = UUID.fromString("01967000-0003-7000-8000-000000000001");
        UUID u2Id = UUID.fromString("01967000-0004-7000-8000-000000000001");

        ActorContext admin = new ActorContext(
            adminId, org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext u1 = new ActorContext(
            u1Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext u2 = new ActorContext(
            u2Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );

        ResourceType roomType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("FLU_SPACE", "Salas Aprobación", "Prueba FLU-001", ResourceNature.SPACE),
            "req-flu-type",
            TEST_CLOCK
        ).data();
        CatalogResource approvalRoom = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "AUD-FLU", "Sala Aprobación", null, 1, true, false, null),
            "req-flu-room",
            TEST_CLOCK
        ).data();

        ResourceType profType = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("FLU_PROF", "Profesionales Aprobación", "Prueba FLU-001", ResourceNature.PERSON),
            "req-flu-ptype",
            TEST_CLOCK
        ).data();
        CatalogResource delegatedProfResource = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(profType.id(), "PF-FLU", "Prof Delegado", null, 1, true, true, profUserId),
            "req-flu-prof",
            TEST_CLOCK
        ).data();
        ActorContext profActor = new ActorContext(
            profUserId, org.id(), ActorType.USER, "PF", OperationalScope.AMB_02_PROFESSIONAL,
            delegatedProfResource.id(), Set.of()
        );

        WeeklyScheduleEntry thursday = new WeeklyScheduleEntry(4, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null);
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, approvalRoom.id(), List.of(thursday), "req-flu-sched-room", TEST_CLOCK
        );
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, delegatedProfResource.id(), List.of(thursday), "req-flu-sched-prof", TEST_CLOCK
        );

        // 2. AC-014: U1 reserva sala exclusividad con requiresApproval=true -> PENDING con expires_at = T0 + 24h
        Instant slot1Start = Instant.parse("2026-12-10T10:00:00Z");
        Instant slot1End = Instant.parse("2026-12-10T11:00:00Z");
        Reservation pendingU1 = A.appReservations().createReservation(
            u1,
            new CreateReservationCommand(approvalRoom.id(), slot1Start, slot1End, 1, null),
            orgContext,
            "req-ac014-u1",
            TEST_CLOCK
        ).data();
        assertThat(pendingU1.status()).isEqualTo(ReservationStatus.PENDING);
        assertThat(pendingU1.pendingReason()).isEqualTo("APPROVAL");
        assertThat(pendingU1.expiresAt()).isEqualTo(T0.plus(Duration.ofHours(24)));

        // Avanzamos reloj a expires_at + 1ms SIN haber corrido ningún job batch
        TEST_CLOCK.setInstant(pendingU1.expiresAt().plusMillis(1));

        // U2 solicita EXACTAMENTE el mismo intervalo [10:00, 11:00) -> expira U1 en línea y crea U2 sin 23P01
        Reservation pendingU2 = A.appReservations().createReservation(
            u2,
            new CreateReservationCommand(approvalRoom.id(), slot1Start, slot1End, 1, null),
            orgContext,
            "req-ac014-u2",
            TEST_CLOCK
        ).data();
        assertThat(pendingU2.status()).isEqualTo(ReservationStatus.PENDING);

        // Verificar que U1 pasó a EXPIRED y su línea a RELEASED, con historial EXPIRED y Outbox RESERVATION_EXPIRED
        try (Connection conn = dbaApiDataSource.getConnection()) {
            try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status, pending_reason, expires_at FROM reservations.reservation WHERE id = ?")) {
                ps.setObject(1, pendingU1.id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("EXPIRED");
                    assertThat(rs.getString("pending_reason")).isNull();
                    assertThat(rs.getTimestamp("expires_at")).isNull();
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status FROM reservations.reservation_line WHERE reservation_id = ?")) {
                ps.setObject(1, pendingU1.id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getString("status")).isEqualTo("RELEASED");
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM traceability.reservation_history "
                    + "WHERE reservation_id = ? AND change_type = 'EXPIRED'")) {
                ps.setObject(1, pendingU1.id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
            try (PreparedStatement ps = conn.prepareStatement(
                "SELECT count(*) FROM events.domain_event_outbox "
                    + "WHERE aggregate_id = ? AND event_type = 'RESERVATION_EXPIRED'")) {
                ps.setObject(1, pendingU1.id());
                try (ResultSet rs = ps.executeQuery()) {
                    assertThat(rs.next()).isTrue();
                    assertThat(rs.getInt(1)).isEqualTo(1);
                }
            }
        }

        // 3. Aprobación por AMB_03 console -> CONFIRMED y fila en reservations.approval_decision
        Reservation confirmedU2 = A.consoleReservations().approveReservation(
            admin, pendingU2.id(), new ApproveReservationCommand("OK Sala"), orgContext, "req-console-appr", TEST_CLOCK
        ).data();
        assertThat(confirmedU2.status()).isEqualTo(ReservationStatus.CONFIRMED);
        ApprovalDecision decision = app.resourcehub.reservations.business.B.approvals()
            .findDecisionByReservationId(pendingU2.id()).orElseThrow();
        assertThat(decision.decision()).isEqualTo(ApprovalDecisionType.APPROVED);

        // 4. Delegación D-17 AMB_02 workspace: profesional rechaza reserva y libera el slot inmediatamente
        Instant slot2Start = Instant.parse("2026-12-10T12:00:00Z");
        Instant slot2End = Instant.parse("2026-12-10T13:00:00Z");
        Reservation profPending = A.appReservations().createReservation(
            u1,
            new CreateReservationCommand(delegatedProfResource.id(), slot2Start, slot2End, 1, null),
            orgContext,
            "req-prof-pending",
            TEST_CLOCK
        ).data();
        Reservation profRejected = A.workspaceAgenda().rejectReservation(
            profActor, profPending.id(), new RejectReservationCommand("Agenda completa"),
            orgContext, "req-prof-reject", TEST_CLOCK
        ).data();
        assertThat(profRejected.status()).isEqualTo(ReservationStatus.REJECTED);

        // Reintentar rechazar misma reserva -> TRANSITION_NOT_ALLOWED
        ReservationsBusinessException doubleRejectEx = catchThrowableOfType(
            () -> A.workspaceAgenda().rejectReservation(
                profActor, profPending.id(), new RejectReservationCommand("Duplicado"),
                orgContext, "req-prof-reject2", TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(doubleRejectEx.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        // U2 puede reservar inmediatamente el slot liberado por REJECT
        Reservation slot2Rebooked = A.appReservations().createReservation(
            u2,
            new CreateReservationCommand(delegatedProfResource.id(), slot2Start, slot2End, 1, null),
            orgContext,
            "req-prof-rebook",
            TEST_CLOCK
        ).data();
        assertThat(slot2Rebooked.status()).isEqualTo(ReservationStatus.PENDING);

        // 5. Verificar MultiTenantJobBusiness (TT-056) ejecutando SQL real sobre PostgreSQL 16+
        TEST_CLOCK.setInstant(slot2Rebooked.expiresAt().plusSeconds(5));
        var jobBusiness = new app.resourcehub.platform.business.logic.instance.MultiTenantJobBusiness(
            app.resourcehub.platform.repository.R.organization(),
            new app.resourcehub.platform.repository.logic.local.TenantConnectionRepository() {
                @Override
                public DataSource openTenantDataSource(UUID organizationId) {
                    return dbaApiDataSource;
                }
            },
            app.resourcehub.platform.business.B.platformAudit(),
            TEST_CLOCK
        );
        ActorContext sysActor = new ActorContext(
            null, null, ActorType.SYSTEM, "SYS", OperationalScope.SYSTEM, null, Set.of()
        );
        var jobReport = jobBusiness.expirePendingReservationsAcrossActiveTenants(
            sysActor, TEST_CLOCK.instant(), "corr-it-job"
        );
        assertThat(jobReport.activeOrganizationsScanned()).isGreaterThanOrEqualTo(1);
        assertThat(jobReport.organizationsFailed()).isZero();
        assertThat(jobReport.totalExpiredReservations()).isEqualTo(1);
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT r.status, rl.status FROM reservations.reservation r "
                     + "JOIN reservations.reservation_line rl ON rl.reservation_id = r.id WHERE r.id = ?")) {
            ps.setObject(1, slot2Rebooked.id());
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getString(1)).isEqualTo("EXPIRED");
                assertThat(rs.getString(2)).isEqualTo("RELEASED");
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
        Path direct = Path.of("db/migration");
        if (Files.isDirectory(direct)) {
            return direct;
        }
        Path parent = Path.of("../../db/migration");
        if (Files.isDirectory(parent)) {
            return parent;
        }
        throw new IllegalStateException("Cannot locate db/migration directory");
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void setInstant(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private record SimpleDriverDataSource(String jdbcUrl, String username, String password) implements DataSource {
        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(jdbcUrl, username, password);
        }

        @Override
        public Connection getConnection(String u, String p) throws SQLException {
            return DriverManager.getConnection(jdbcUrl, u, p);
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
