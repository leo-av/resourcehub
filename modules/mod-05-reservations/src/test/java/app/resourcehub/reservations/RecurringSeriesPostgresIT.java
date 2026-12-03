package app.resourcehub.reservations;

import app.resourcehub.availability.business.structs.WeeklyScheduleEntry;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.reservations.api.A;
import app.resourcehub.reservations.business.structs.CreateRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.CreateReservationCommand;
import app.resourcehub.reservations.business.structs.ModifyRecurringSeriesCommand;
import app.resourcehub.reservations.business.structs.RecurringSeriesResult;
import app.resourcehub.reservations.business.structs.ReservationLineRequest;
import app.resourcehub.reservations.business.structs.ReservationStatus;
import app.resourcehub.reservations.business.structs.ReservationsBusinessException;
import app.resourcehub.reservations.business.structs.SeriesConflictPolicy;
import app.resourcehub.reservations.business.structs.SeriesFrequency;
import app.resourcehub.reservations.business.structs.SeriesLimits;
import app.resourcehub.reservations.business.structs.SeriesModificationScope;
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
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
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

@DisplayName("TT-057 & TT-058 [PRU-03 / PRU-04 / PRU-05 / PRU-06 / AC-015 / AC-016] — Series DST PostgreSQL 16+")
class RecurringSeriesPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Instant T0 = Instant.parse("2027-03-01T07:00:00Z");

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
            null,
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> new SeriesLimits(s.seriesMaxHorizonDays(), s.seriesMaxOccurrences()))
                .orElse(SeriesLimits.DEFAULT)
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
    @DisplayName("PRU-03/04/05/06 AC-015 & AC-016: V14 (14 cols + FK), ALL_OR_NOTHING rollback, SKIP_CONFLICTS, DST y scope")
    void shouldPersistV14RecurringSeriesWithDstAndConflictPoliciesInPostgres() throws SQLException {
        // 1. Verificar tabla V14 reservations.reservation_series (14 cols) y FK fk_reservation_series
        List<String> seriesCols = new ArrayList<>();
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT column_name FROM information_schema.columns "
                     + "WHERE table_schema = 'reservations' AND table_name = 'reservation_series' "
                     + "ORDER BY ordinal_position")) {
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    seriesCols.add(rs.getString(1));
                }
            }
        }
        assertThat(seriesCols).containsExactly(
            "id", "requester_id", "holder_id", "frequency_code", "days_of_week_mask", "conflict_policy",
            "local_start_time", "duration_minutes", "series_start_date", "series_end_date",
            "requested_occurrences", "created_occurrences", "skipped_occurrences", "created_at"
        );

        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM pg_catalog.pg_constraint WHERE conname = 'fk_reservation_series'");
             ResultSet rs = ps.executeQuery()) {
            assertThat(rs.next()).isTrue();
            assertThat(rs.getInt(1)).isEqualTo(1);
        }

        Organization org = app.resourcehub.platform.business.B.organization()
            .resolveActiveOrgBySlug("resourcehub-demo");
        OrganizationContext orgContext = new OrganizationContext(org.id(), org.slug(), org.initialTimeZoneId());

        UUID adminId = UUID.fromString("01968000-0001-7000-8000-000000000001");
        UUID u1Id = UUID.fromString("01968000-0002-7000-8000-000000000001");
        UUID u2Id = UUID.fromString("01968000-0003-7000-8000-000000000001");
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
            new CreateResourceTypeCommand("FLU_SERIES", "Salas Recurrencia", "Prueba FLU-002", ResourceNature.SPACE),
            "req-series-type",
            TEST_CLOCK
        ).data();
        CatalogResource room = app.resourcehub.resources.api.A.consoleCatalog().createResource(
            admin,
            new CreateResourceCommand(roomType.id(), "SALA-SER", "Sala Series DST", null, 1, false, false, null),
            "req-series-room",
            TEST_CLOCK
        ).data();

        List<WeeklyScheduleEntry> fullWeek = new ArrayList<>();
        for (int day = 1; day <= 7; day++) {
            fullWeek.add(new WeeklyScheduleEntry(day, LocalTime.of(8, 0), LocalTime.of(20, 0), null, null));
        }
        app.resourcehub.availability.api.A.consoleAvailability().replaceWeeklySchedule(
            admin, room.id(), fullWeek, "req-series-sched", TEST_CLOCK
        );

        // 2. AC-015: Bloquear la 2ª ocurrencia (2027-03-09 10:00..11:00 Madrid = 09:00Z..10:00Z)
        A.appReservations().createReservation(
            u2,
            new CreateReservationCommand(List.of(new ReservationLineRequest(
                room.id(), Instant.parse("2027-03-09T09:00:00Z"), Instant.parse("2027-03-09T10:00:00Z"), 1
            )), null),
            orgContext,
            "req-series-blocker",
            TEST_CLOCK
        );

        ReservationsBusinessException atomicFail = catchThrowableOfType(
            () -> A.appReservations().createRecurringSeries(
                u1,
                new CreateRecurringSeriesCommand(
                    room.id(), SeriesFrequency.DAILY, Set.of(), SeriesConflictPolicy.ALL_OR_NOTHING,
                    LocalTime.of(10, 0), 60, LocalDate.of(2027, 3, 8), 4
                ),
                orgContext,
                "req-series-aon",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(atomicFail).isNotNull();
        assertThat(atomicFail.getErrorCode()).isEqualTo(ErrorCode.BOOKING_CONFLICT);
        assertThat(countSeriesRows()).isZero();

        RecurringSeriesResult skipResult = A.appReservations().createRecurringSeries(
            u1,
            new CreateRecurringSeriesCommand(
                room.id(), SeriesFrequency.DAILY, Set.of(), SeriesConflictPolicy.SKIP_CONFLICTS,
                LocalTime.of(10, 0), 60, LocalDate.of(2027, 3, 8), 4
            ),
            orgContext,
            "req-series-skip",
            TEST_CLOCK
        ).data();
        assertThat(skipResult.series().createdOccurrences()).isEqualTo(3);
        assertThat(skipResult.series().skippedOccurrences()).isEqualTo(1);
        assertThat(skipResult.reservations()).hasSize(3);
        assertThat(countSeriesRows()).isEqualTo(1);
        assertThat(countReservationsInSeries(skipResult.series().id())).isEqualTo(3);

        // 3. AC-016: Serie semanal a las 09:00 Europe/Madrid cruzando cambio DST 2027-03-28
        RecurringSeriesResult dstSeries = A.appReservations().createRecurringSeries(
            u1,
            new CreateRecurringSeriesCommand(
                room.id(), SeriesFrequency.WEEKLY, Set.of(DayOfWeek.SUNDAY), SeriesConflictPolicy.ALL_OR_NOTHING,
                LocalTime.of(9, 0), 60, LocalDate.of(2027, 3, 21), LocalDate.of(2027, 4, 4)
            ),
            orgContext,
            "req-series-dst",
            TEST_CLOCK
        ).data();
        assertThat(dstSeries.reservations()).hasSize(3);
        assertThat(dstSeries.reservations().get(0).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-03-21T08:00:00Z"));
        assertThat(dstSeries.reservations().get(1).lines().get(0).startAt())
            .isEqualTo(Instant.parse("2027-03-28T07:00:00Z"));

        // 4. ALL_FUTURE reprogramación de skipResult (10:00 -> 15:00 Madrid) en PG real
        RecurringSeriesResult rescheduled = A.appReservations().modifyRecurringSeries(
            u1,
            skipResult.series().id(),
            new ModifyRecurringSeriesCommand(
                SeriesModificationScope.ALL_FUTURE, null, false,
                LocalTime.of(15, 0), 60, null, SeriesConflictPolicy.ALL_OR_NOTHING
            ),
            orgContext,
            "req-series-resched",
            TEST_CLOCK
        ).data();
        assertThat(rescheduled.reservations()).hasSize(3);
        assertThat(rescheduled.reservations()).allSatisfy(r -> assertThat(
            r.lines().get(0).startAt().atZone(ZoneId.of("Europe/Madrid")).toLocalTime()
        ).isEqualTo(LocalTime.of(15, 0)));

        // 5. THIS_AND_FOLLOWING cancelación desde ocurrencia 2 mantiene ocurrencia 1 y cancela 2 & 3
        UUID secondOccId = dstSeries.reservations().get(1).id();
        RecurringSeriesResult cancelledTail = A.appReservations().modifyRecurringSeries(
            u1,
            dstSeries.series().id(),
            ModifyRecurringSeriesCommand.cancelScope(SeriesModificationScope.THIS_AND_FOLLOWING, secondOccId),
            orgContext,
            "req-series-cancel",
            TEST_CLOCK
        ).data();
        assertThat(cancelledTail.reservations()).hasSize(2);
        assertThat(cancelledTail.reservations()).allMatch(r -> r.status() == ReservationStatus.CANCELLED);

        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM events.domain_event_outbox "
                     + "WHERE event_type IN ('RESERVATION_SERIES_CREATED', "
                     + "'RESERVATION_SERIES_MODIFIED', 'RESERVATION_SERIES_CANCELLED')");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            assertThat(rs.getInt(1)).isGreaterThanOrEqualTo(4);
        }

        // 5. Límite org supera 52 ocurrencias -> ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED HTTP 422
        ReservationsBusinessException limitEx = catchThrowableOfType(
            () -> A.appReservations().createRecurringSeries(
                u1,
                new CreateRecurringSeriesCommand(
                    room.id(), SeriesFrequency.DAILY, Set.of(), SeriesConflictPolicy.ALL_OR_NOTHING,
                    LocalTime.of(12, 0), 30, LocalDate.of(2027, 5, 1), 60
                ),
                orgContext,
                "req-series-limit",
                TEST_CLOCK
            ),
            ReservationsBusinessException.class
        );
        assertThat(limitEx).isNotNull();
        assertThat(limitEx.getErrorCode()).isEqualTo(ErrorCode.BOOKING_SERIES_LIMIT_EXCEEDED);
        assertThat(A.appReservations().toInternalProblem(limitEx, "/api/v1/app/recurring-series", "req-series-limit")
            .status()).isEqualTo(422);
    }

    private static int countSeriesRows() throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM reservations.reservation_series");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static int countReservationsInSeries(UUID seriesId) throws SQLException {
        try (Connection conn = dbaApiDataSource.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                 "SELECT COUNT(*) FROM reservations.reservation WHERE series_id = ?")) {
            ps.setObject(1, seriesId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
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
