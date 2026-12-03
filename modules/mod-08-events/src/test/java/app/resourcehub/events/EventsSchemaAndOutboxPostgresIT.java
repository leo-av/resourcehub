package app.resourcehub.events;

import app.resourcehub.access.business.structs.CreateConsoleUserCommand;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.access.business.structs.UserRole;
import app.resourcehub.events.api.A;
import app.resourcehub.events.business.B;
import app.resourcehub.events.business.structs.DispatchNotificationCommand;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.IdempotencyDecision;
import app.resourcehub.events.business.structs.IdempotencyStatus;
import app.resourcehub.events.business.structs.NotificationChannelCode;
import app.resourcehub.events.business.structs.NotificationDispatch;
import app.resourcehub.events.business.structs.NotificationDispatchStatus;
import app.resourcehub.events.business.structs.OutboxRelayReport;
import app.resourcehub.events.business.structs.PublishDomainEventCommand;
import app.resourcehub.events.business.structs.TransientNotificationPayload;
import app.resourcehub.events.repository.R;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.repository.base.SharedTransactionContext;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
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
import java.time.ZoneOffset;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.logging.Logger;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TT-052..054 [PRU-03 / PRU-05 / PRU-10] — Flyway V12 events, Idempotencia PG, Outbox SKIP LOCKED y Notificaciones 0-PII")
class EventsSchemaAndOutboxPostgresIT {

    private static final String POSTGRES_IMAGE = "postgres:16.6-bookworm";
    private static final String ADMIN_USER = "admin";
    private static final String ADMIN_PASS = "admin_test_pass";
    private static final String DBA_API_USER = "dba_api";
    private static final String DBA_API_PASS = "dba_api_test_pass";
    private static final Instant T0 = Instant.parse("2026-12-02T11:00:00Z");

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(POSTGRES_IMAGE)
        .withDatabaseName("resourcehub")
        .withUsername("postgres")
        .withPassword("postgres");

    private static DataSource dbaApiDataSource;
    private static MigrateResult migrateResult;

    @BeforeAll
    static void startPostgres() throws SQLException, IOException {
        POSTGRES.start();
        provisionRoles();
        Path migrationRoot = resolveMigrationsDirectory();
        Path v1File = migrationRoot.resolve("V1__init_extensions_and_schemas.sql");
        Path orgDir = migrationRoot.resolve("organization");
        Path tempDir = Files.createTempDirectory("rh-events-flyway-");
        try {
            Files.copy(v1File, tempDir.resolve(v1File.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            try (Stream<Path> files = Files.list(orgDir)) {
                for (Path sql : files.filter(p -> p.toString().endsWith(".sql")).toList()) {
                    Files.copy(sql, tempDir.resolve(sql.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            migrateResult = Flyway.configure()
                .dataSource(POSTGRES.getJdbcUrl(), ADMIN_USER, ADMIN_PASS)
                .locations("filesystem:" + tempDir.toAbsolutePath())
                .load()
                .migrate();
        } finally {
            try (Stream<Path> walk = Files.walk(tempDir)) {
                walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                    try {
                        Files.deleteIfExists(path);
                    } catch (IOException ignored) {
                        // best-effort cleanup
                    }
                });
            }
        }
        dbaApiDataSource = new SimpleDriverDataSource(POSTGRES.getJdbcUrl(), DBA_API_USER, DBA_API_PASS);
        app.resourcehub.access.XF.init(dbaApiDataSource, Clock.fixed(T0, ZoneOffset.UTC), o -> false, ev -> {
        }, p -> true);
        XF.init(dbaApiDataSource, Clock.fixed(T0, ZoneOffset.UTC), null, null, null);
    }

    @AfterAll
    static void stopPostgres() {
        XF.terminate();
        app.resourcehub.access.XF.terminate();
        if (POSTGRES.isRunning()) {
            POSTGRES.stop();
        }
    }

    @Test
    @DisplayName("PRU-03: V12 crea idempotent_operation (9), domain_event_outbox (13) y notification_dispatch (9) sin PII")
    void shouldVerifyV12TablesColumnsAndZeroPiiSchema() throws SQLException {
        assertThat(migrateResult.migrationsExecuted).isGreaterThanOrEqualTo(9);
        try (Connection conn = dbaApiDataSource.getConnection()) {
            assertThat(countColumns(conn, "events", "idempotent_operation")).isEqualTo(9);
            assertThat(countColumns(conn, "events", "domain_event_outbox")).isEqualTo(13);
            assertThat(countColumns(conn, "events", "notification_dispatch")).isEqualTo(9);
        }
    }

    @Test
    @DisplayName("PRU-03 / PRU-05 [TT-052]: Idempotencia persistente en PG bloquea 400801, 500801 y soporta replay")
    void shouldPersistIdempotentOperationsAcrossTransactionsInPostgres() {
        String actor = "actor-" + UUID.randomUUID();
        String op = "BOOKING_CREATE";
        String key = "idem-" + UUID.randomUUID();
        String payload = "{\"slot\":\"2026-12-10T10:00Z\"}";

        IdempotencyDecision start = B.idempotency()
            .checkOrStartIdempotentOp(actor, op, key, payload, Duration.ofHours(2));
        assertThat(start.status()).isEqualTo(IdempotencyStatus.STARTED);

        assertThatThrownBy(() -> B.idempotency().checkOrStartIdempotentOp(actor, op, key, payload, Duration.ofHours(2)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EVENTS_IDEMPOTENCY_IN_PROGRESS));

        B.idempotency().completeIdempotentOp(actor, op, key, "ACCEPTED", "{\"id\":\"r-1\"}");

        IdempotencyDecision replay = B.idempotency()
            .checkOrStartIdempotentOp(actor, op, key, payload, Duration.ofHours(2));
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.responseBodyJson().replaceAll("\\s+", "")).isEqualTo("{\"id\":\"r-1\"}");

        assertThatThrownBy(() -> B.idempotency()
            .checkOrStartIdempotentOp(actor, op, key, "{\"slot\":\"2026-12-10T12:00Z\"}", Duration.ofHours(2)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EVENTS_IDEMPOTENCY_CONFLICT));
    }

    @Test
    @DisplayName("PRU-05 / PRU-10 [TT-053]: SharedTransactionContext rollback borra evento Outbox y SKIP LOCKED reparte sin solapamiento")
    void shouldParticipateInSharedTransactionRollbackAndClaimDisjointBatchesWithSkipLocked() throws Exception {
        UUID orgId = UUID.randomUUID();
        UUID rolledBackAggId = UUID.randomUUID();

        try (Connection conn = dbaApiDataSource.getConnection()) {
            conn.setAutoCommit(false);
            SharedTransactionContext.executeWithBoundResource(conn, () -> {
                DomainEventEnvelope rolledBack = B.outbox().publishInCurrentTx(new PublishDomainEventCommand(
                    orgId, "RESERVATION", rolledBackAggId, "RESERVATION_CREATED", 1, "{\"k\":\"v\"}", "corr-rb"
                ));
                assertThat(R.outbox().findById(rolledBack.id())).isPresent();
                conn.rollback();
                return null;
            });
        }
        try (Connection verify = dbaApiDataSource.getConnection();
             PreparedStatement ps = verify.prepareStatement(
                 "SELECT COUNT(*) FROM events.domain_event_outbox WHERE aggregate_id = ?")) {
            ps.setObject(1, rolledBackAggId);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                assertThat(rs.getInt(1)).isZero();
            }
        }

        DomainEventEnvelope ev1 = B.outbox().publishInCurrentTx(new PublishDomainEventCommand(
            orgId, "RESERVATION", UUID.randomUUID(), "EV_SKIP_1", 1, "{\"seq\":1}", "corr-s1"
        ));
        DomainEventEnvelope ev2 = B.outbox().publishInCurrentTx(new PublishDomainEventCommand(
            orgId, "RESERVATION", UUID.randomUUID(), "EV_SKIP_2", 1, "{\"seq\":2}", "corr-s2"
        ));

        Set<UUID> claimedByWorker1 = ConcurrentHashMap.newKeySet();
        Set<UUID> claimedByWorker2 = ConcurrentHashMap.newKeySet();
        CountDownLatch worker1Locked = new CountDownLatch(1);
        CountDownLatch allowCommit = new CountDownLatch(1);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            Future<?> f1 = pool.submit(() -> {
                try (Connection c1 = dbaApiDataSource.getConnection()) {
                    c1.setAutoCommit(false);
                    SharedTransactionContext.executeWithBoundResource(c1, () -> {
                        List<StoredOutboxEvent> batch1 = R.outbox().claimPendingBatch(1, T0);
                        batch1.forEach(e -> claimedByWorker1.add(e.id()));
                        worker1Locked.countDown();
                        allowCommit.await();
                        c1.commit();
                        return null;
                    });
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });

            Future<?> f2 = pool.submit(() -> {
                try {
                    worker1Locked.await();
                    try (Connection c2 = dbaApiDataSource.getConnection()) {
                        c2.setAutoCommit(false);
                        SharedTransactionContext.executeWithBoundResource(c2, () -> {
                            List<StoredOutboxEvent> batch2 = R.outbox().claimPendingBatch(1, T0);
                            batch2.forEach(e -> claimedByWorker2.add(e.id()));
                            c2.commit();
                            return null;
                        });
                    }
                    allowCommit.countDown();
                } catch (Exception ex) {
                    throw new IllegalStateException(ex);
                }
            });

            f1.get();
            f2.get();
        } finally {
            pool.shutdownNow();
        }

        assertThat(claimedByWorker1).hasSize(1);
        assertThat(claimedByWorker2).hasSize(1);
        assertThat(claimedByWorker1).doesNotContainAnyElementsOf(claimedByWorker2);
        assertThat(Set.of(ev1.id(), ev2.id())).containsAll(claimedByWorker1).containsAll(claimedByWorker2);

        List<DomainEventEnvelope> delivered = new CopyOnWriteArrayList<>();
        XF.terminate();
        XF.init(dbaApiDataSource, Clock.fixed(T0, ZoneOffset.UTC), delivered::add, null, null);
        OutboxRelayReport report = B.outbox().relayPendingBatch(10);
        assertThat(report.publishedCount()).isEqualTo(2);
        assertThat(delivered).hasSize(2);
    }

    @Test
    @DisplayName("PRU-03 / PRU-05 [TT-054]: Outbox -> NotificationDispatch resuelve PII al vuelo desde MOD-02 sin almacenar PII en events")
    void shouldDispatchNotificationResolvingEmailFromAccessVaultWithoutPersistingPii() throws SQLException {
        UUID orgId = UUID.randomUUID();
        UserManagement createdUser = app.resourcehub.access.business.B.users().createConsoleUser(
            orgId,
            new CreateConsoleUserCommand(
                UserRole.US,
                "notif.user." + UUID.randomUUID() + "@alfa.es",
                "Usuario Notificado",
                null,
                "PassValid123!".toCharArray(),
                null
            )
        );

        CopyOnWriteArrayList<TransientNotificationPayload> sentPayloads = new CopyOnWriteArrayList<>();
        XF.terminate();
        XF.init(
            dbaApiDataSource,
            Clock.fixed(T0, ZoneOffset.UTC),
            envelope -> {
                if ("FORCED_BLOCK_CANCELLATION".equals(envelope.eventType())) {
                    B.notifications().dispatchNotification(new DispatchNotificationCommand(
                        envelope.id(),
                        createdUser.id(),
                        envelope.eventType(),
                        NotificationChannelCode.TRANSACTIONAL_MAIL,
                        envelope.correlationId(),
                        "Reserva cancelada por bloqueo de emergencia"
                    ));
                }
            },
            null,
            sentPayloads::add
        );

        DomainEventEnvelope sourceEvent = B.outbox().publishInCurrentTx(new PublishDomainEventCommand(
            orgId,
            "RESERVATION",
            UUID.randomUUID(),
            "FORCED_BLOCK_CANCELLATION",
            1,
            "{\"recipientUserId\":\"" + createdUser.id() + "\"}",
            "corr-notif-it"
        ));

        OutboxRelayReport relay = A.outboxRelay().relayPendingBatch(10, "req-it-notif").getData();
        assertThat(relay.publishedCount()).isEqualTo(1);
        assertThat(sentPayloads).hasSize(1);
        assertThat(sentPayloads.get(0).deliveryAddress()).isEqualTo(createdUser.email());
        assertThat(sentPayloads.get(0).displayLabel()).isEqualTo("Usuario Notificado");

        NotificationDispatch repeated = B.notifications().dispatchNotification(new DispatchNotificationCommand(
            sourceEvent.id(),
            createdUser.id(),
            "FORCED_BLOCK_CANCELLATION",
            NotificationChannelCode.TRANSACTIONAL_MAIL,
            "corr-notif-it",
            "Reserva cancelada por bloqueo de emergencia"
        ));
        assertThat(repeated.status()).isEqualTo(NotificationDispatchStatus.SENT);
        assertThat(sentPayloads).hasSize(1);
    }

    private static int countColumns(Connection conn, String schema, String table) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
            "SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = ? AND table_name = ?")) {
            ps.setString(1, schema);
            ps.setString(2, table);
            try (ResultSet rs = ps.executeQuery()) {
                assertThat(rs.next()).isTrue();
                return rs.getInt(1);
            }
        }
    }

    private static void provisionRoles() throws SQLException {
        try (Connection rootConn = DriverManager.getConnection(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
             Statement stmt = rootConn.createStatement()) {
            stmt.execute("CREATE ROLE " + ADMIN_USER + " WITH LOGIN SUPERUSER PASSWORD '" + ADMIN_PASS + "'");
            stmt.execute("CREATE ROLE " + DBA_API_USER + " WITH LOGIN NOSUPERUSER PASSWORD '" + DBA_API_PASS + "'");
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
        throw new IllegalStateException("Could not locate db/migration directory");
    }

    private static final class SimpleDriverDataSource implements DataSource {
        private final String url;
        private final String user;
        private final String pass;

        private SimpleDriverDataSource(String url, String user, String pass) {
            this.url = url;
            this.user = user;
            this.pass = pass;
        }

        @Override
        public Connection getConnection() throws SQLException {
            return DriverManager.getConnection(url, user, pass);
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
