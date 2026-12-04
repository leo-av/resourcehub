package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.B;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.JoinWaitlistCommand;
import app.resourcehub.reservations.business.structs.Reservation;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.WaitlistEntry;
import app.resourcehub.reservations.business.structs.WaitlistPromotionMode;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.reservations.business.structs.WaitlistStatus;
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
import java.util.concurrent.atomic.AtomicReference;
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

@DisplayName("TT-059 & TT-060 [PRU-03 / PRU-04 / PRU-05 / PRU-06 / AC-017] — Waitlist V15 y Promoción PG 16+")
class WaitlistPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Instant T0 = Instant.parse("2027-04-01T08:00:00Z");

    private static final MutableClock TEST_CLOCK = new MutableClock(T0);
    private static final AtomicReference<OrganizationContext> ACTIVE_ORG_CTX = new AtomicReference<>();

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
        app.resourcehub.events.XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            (DomainEventEnvelope env) -> {
                OrganizationContext orgCtx = ACTIVE_ORG_CTX.get();
                if (orgCtx != null) {
                    B.waitlist().onDomainEvent(env, orgCtx);
                }
            },
            null,
            null
        );
        XF.init(
            dbaApiDataSource,
            TEST_CLOCK,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> new WaitlistSettings(s.waitlistMaxEntries(), s.waitlistOfferWindowMinutes()))
                .orElse(WaitlistSettings.DEFAULT)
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
    @DisplayName("PRU-03/04/05/06 AC-017: V15 (14 cols + FK + índice), Outbox -> OFFER -> caducidad -> salto y aceptación")
    void shouldPersistV15WaitlistPromoteViaOutboxJumpOnExpiryAndAcceptInPostgres() throws SQLException {
        // 1. Verificar tabla V15 reservations.waitlist_entry (14 cols) + FK fk_waitlist_offered_res
        List<String> cols = new ArrayList<>();
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT column_name FROM information_schema.columns "
                     + "WHERE table_schema = 'reservations' AND table_name = 'waitlist_entry' "
                     + "ORDER BY ordinal_position")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    cols.add(rs.getString(1));
                }
            }
        }
        assertThat(cols).containsExactly(
            "id", "resource_id", "holder_id", "requester_id", "start_at", "end_at",
            "requested_units", "priority_score", "promotion_mode", "status",
            "offered_reservation_id", "offer_expires_at", "created_at", "updated_at"
        );

        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM pg_catalog.pg_constraint WHERE conname = 'fk_waitlist_offered_res'");
             ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }

        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());
        ACTIVE_ORG_CTX.set(orgContext);

        UUID adminId = UUID.fromString("01969000-0001-7000-8000-000000000001");
        UUID u1Id = UUID.fromString("01969000-0002-7000-8000-000000000001");
        UUID u2Id = UUID.fromString("01969000-0003-7000-8000-000000000001");
        UUID u3Id = UUID.fromString("01969000-0004-7000-8000-000000000001");
        UUID u4Id = UUID.fromString("01969000-0005-7000-8000-000000000001");

        ActorContext admin = new ActorContext(
            adminId, org.id(), ActorType.USER, "AD", OperationalScope.AMB_03_MANAGEMENT, null, Set.of()
        );
        ActorContext u1 = new ActorContext(
            u1Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext u2 = new ActorContext(
            u2Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext u3 = new ActorContext(
            u3Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );
        ActorContext u4 = new ActorContext(
            u4Id, org.id(), ActorType.USER, "US", OperationalScope.AMB_01_CLIENT, null, Set.of()
        );

        ResourceType type = app.resourcehub.resources.api.A.consoleCatalog().createResourceType(
            admin,
            new CreateResourceTypeCommand("FLU_WAIT", "Pistas Waitlist", "Prueba FLU-003", ResourceNature.SPACE),
            "req-wl-type",
            TEST_CLOCK
        ).data();
        CatalogResource court = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(type.id(), "PISTA-WL", "Pista Waitlist", null, 1, false, false, null),
            "req-wl-court",
            TEST_CLOCK
        ).data();

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            fullWeek.add(new WeeklyScheduleEntry(day, LocalTime.of(8, 0), LocalTime.of(22, 0), null, null));
        }
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, court.id(), fullWeek, "req-wl-sched", TEST_CLOCK
        );

        Instant slotStart = Instant.parse("2027-04-08T10:00:00Z");
        Instant slotEnd = Instant.parse("2027-04-08T11:00:00Z");

        // 2. Hueco libre -> 500503 BOOKING_WAITLIST_SLOT_AVAILABLE (422)
        ReservationsBusinessException freeEx = catchThrowableOfType(
            () -> A.appReservations().joinWaitlist(
                u1,
                new JoinWaitlistCommand(court.id(), slotStart, slotEnd, 1, WaitlistPromotionMode.OFFER),
                orgContext,
                "req-wl-free",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(freeEx).isNotNull();
        assertThat(freeEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_WAITLIST_SLOT_AVAILABLE);
        assertThat(A.appReservations().toInternalProblem(freeEx, "/api/v1/app/waitlist", "req-wl-free")
            .status()).isEqualTo(422);

        // 3. U3 ocupa el recurso; U1 (prio 0, 09:00) y U2 (prio 100, 09:05) entran en cola
        Reservation u3Res = A.appReservations().createReservation(
            u3,
            new CreateReservationCommand(List.of(
                new ReservationLineRequest(court.id(), slotStart, slotEnd, 1)
            ), null),
            orgContext,
            "req-wl-u3",
            TEST_CLOCK
        ).data();

        B.waitlist().registerPriorityScoreResolver((holderId, resId) -> u2Id.equals(holderId) ? 100 : 0);

        TEST_CLOCK.setInstant(Instant.parse("2027-04-01T09:00:00Z"));
        WaitlistEntry w1 = A.appReservations().joinWaitlist(
            u1,
            new JoinWaitlistCommand(court.id(), slotStart, slotEnd, 1, WaitlistPromotionMode.OFFER),
            orgContext,
            "req-wl-w1",
            TEST_CLOCK
        ).data();
        assertThat(w1.status()).isEqualTo(WaitlistStatus.ACTIVA);

        TEST_CLOCK.setInstant(Instant.parse("2027-04-01T09:05:00Z"));
        WaitlistEntry w2 = A.appReservations().joinWaitlist(
            u2,
            new JoinWaitlistCommand(court.id(), slotStart, slotEnd, 1, WaitlistPromotionMode.OFFER),
            orgContext,
            "req-wl-w2",
            TEST_CLOCK
        ).data();
        assertThat(w2.priorityScore()).isEqualTo(100);

        // 4. U3 cancela -> Outbox relay dispara WaitlistBusiness.onDomainEvent -> U2 recibe OFRECIDA + PENDING
        TEST_CLOCK.setInstant(Instant.parse("2027-04-01T10:00:00Z"));
        A.appReservations().cancelReservation(u3, u3Res.id(), "req-wl-u3-cancel", TEST_CLOCK);
        var relayReport = app.resourcehub.events.business.B.outbox().relayPendingBatch(20);
        assertThat(relayReport.publishedCount()).isGreaterThanOrEqualTo(1);

        WaitlistEntry w2AfterPromo = A.appReservations().listOwnWaitlist(u2, "req-wl-u2-list", TEST_CLOCK)
            .data().getFirst();
        assertThat(w2AfterPromo.status()).isEqualTo(WaitlistStatus.OFRECIDA);
        assertThat(w2AfterPromo.offeredReservationId()).isNotNull();

        // U4 no puede reservar mientras dura la oferta a U2 (BOOKING_CONFLICT)
        ReservationsBusinessException conflictEx = catchThrowableOfType(
            () -> A.appReservations().createReservation(
                u4,
                new CreateReservationCommand(List.of(
                    new ReservationLineRequest(court.id(), slotStart, slotEnd, 1)
                ), null),
                orgContext,
                "req-wl-u4",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(conflictEx).isNotNull();
        assertThat(conflictEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);

        // 5. Pasan 16 min (waitlistOfferWindow=15m): U2 intenta aceptar tarde -> caduca y salta a U1
        TEST_CLOCK.advance(Duration.ofMinutes(16));
        ReservationsBusinessException lateEx = catchThrowableOfType(
            () -> A.appReservations().acceptWaitlistOffer(
                u2, w2.id(), orgContext, "req-wl-u2-late", TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(lateEx).isNotNull();
        assertThat(lateEx.getErrorCode()).isEqualTo(ErrorCode.TRANSITION_NOT_ALLOWED);

        WaitlistEntry w2Expired = A.appReservations().listOwnWaitlist(u2, "req-wl-u2-exp", TEST_CLOCK)
            .data().getFirst();
        assertThat(w2Expired.status()).isEqualTo(WaitlistStatus.CADUCADA);

        // U1 debe estar ahora en OFRECIDA y puede aceptar -> reserva CONFIRMED
        WaitlistEntry w1Offered = A.appReservations().listOwnWaitlist(u1, "req-wl-u1-off", TEST_CLOCK)
            .data().getFirst();
        assertThat(w1Offered.status()).isEqualTo(WaitlistStatus.OFRECIDA);

        Reservation u1Confirmed = A.appReservations().acceptWaitlistOffer(
            u1, w1.id(), orgContext, "req-wl-u1-accept", TEST_CLOCK
        ).data();
        assertThat(u1Confirmed.status()).isEqualTo(ReservationStatus.CONFIRMED);
        assertThat(A.appReservations().listOwnWaitlist(u1, "req-wl-u1-acc", TEST_CLOCK)
            .data().getFirst().status()).isEqualTo(WaitlistStatus.ACEPTADA);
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

        private void advance(Duration d) {
            this.current = this.current.plus(d);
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
