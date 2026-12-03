package app.resourcehub.events.repository.logic.local;

import app.resourcehub.events.repository.base.PostgresRepository;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class OutboxEventRepository extends PostgresRepository {

    public OutboxEventRepository() {
        super();
    }

    public OutboxEventRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredOutboxEvent insert(StoredOutboxEvent event) {
        String sql = """
            INSERT INTO events.domain_event_outbox (
                id, organization_id, aggregate_type, aggregate_id, event_type,
                schema_version, payload_json, correlation_id, publish_status,
                retry_count, next_attempt_at, occurred_at, published_at
            ) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSONB), ?, ?, ?, ?, ?, ?)
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, event.id());
                ps.setObject(2, event.organizationId());
                ps.setString(3, event.aggregateType());
                ps.setObject(4, event.aggregateId());
                ps.setString(5, event.eventType());
                ps.setInt(6, event.schemaVersion());
                ps.setString(7, event.payloadJson());
                ps.setString(8, event.correlationId());
                ps.setString(9, event.publishStatus());
                ps.setInt(10, event.retryCount());
                ps.setTimestamp(11, Timestamp.from(event.nextAttemptAt()));
                ps.setTimestamp(12, Timestamp.from(event.occurredAt()));
                if (event.publishedAt() != null) {
                    ps.setTimestamp(13, Timestamp.from(event.publishedAt()));
                } else {
                    ps.setNull(13, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
                }
                ps.executeUpdate();
                return event;
            }
        }, "insertOutboxEvent");
    }

    public Optional<StoredOutboxEvent> findById(UUID eventId) {
        String sql = """
            SELECT id, organization_id, aggregate_type, aggregate_id, event_type,
                   schema_version, payload_json::text, correlation_id, publish_status,
                   retry_count, next_attempt_at, occurred_at, published_at
            FROM events.domain_event_outbox
            WHERE id = ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(mapRow(rs));
                }
            }
        }, "findOutboxEventById");
    }

    public List<StoredOutboxEvent> claimPendingBatch(int batchSize, Instant now) {
        if (!isConfigured()) {
            return List.of();
        }
        String sql = """
            SELECT id, organization_id, aggregate_type, aggregate_id, event_type,
                   schema_version, payload_json::text, correlation_id, publish_status,
                   retry_count, next_attempt_at, occurred_at, published_at
            FROM events.domain_event_outbox
            WHERE publish_status = 'PENDING' AND next_attempt_at <= ?
            ORDER BY next_attempt_at ASC, occurred_at ASC
            LIMIT ?
            FOR UPDATE SKIP LOCKED
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(now));
                ps.setInt(2, batchSize);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredOutboxEvent> result = new ArrayList<>();
                    while (rs.next()) {
                        result.add(mapRow(rs));
                    }
                    return result;
                }
            }
        }, "claimPendingBatch");
    }

    public StoredOutboxEvent markPublished(UUID eventId, Instant publishedAt) {
        String sql = """
            UPDATE events.domain_event_outbox
            SET publish_status = 'PUBLISHED', published_at = ?
            WHERE id = ?
            RETURNING id, organization_id, aggregate_type, aggregate_id, event_type,
                      schema_version, payload_json::text, correlation_id, publish_status,
                      retry_count, next_attempt_at, occurred_at, published_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(publishedAt));
                ps.setObject(2, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Outbox event not found: " + eventId);
                    }
                    return mapRow(rs);
                }
            }
        }, "markPublished");
    }

    public StoredOutboxEvent markRetryOrDeadLetter(
        UUID eventId,
        int nextRetryCount,
        Instant nextAttemptAt,
        String targetStatus
    ) {
        String sql = """
            UPDATE events.domain_event_outbox
            SET publish_status = ?, retry_count = ?, next_attempt_at = ?
            WHERE id = ?
            RETURNING id, organization_id, aggregate_type, aggregate_id, event_type,
                      schema_version, payload_json::text, correlation_id, publish_status,
                      retry_count, next_attempt_at, occurred_at, published_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, targetStatus);
                ps.setInt(2, nextRetryCount);
                ps.setTimestamp(3, Timestamp.from(nextAttemptAt));
                ps.setObject(4, eventId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Outbox event not found: " + eventId);
                    }
                    return mapRow(rs);
                }
            }
        }, "markRetryOrDeadLetter");
    }

    private static StoredOutboxEvent mapRow(ResultSet rs) throws SQLException {
        Timestamp publishedTs = rs.getTimestamp("published_at");
        return new StoredOutboxEvent(
            rs.getObject("id", UUID.class),
            rs.getObject("organization_id", UUID.class),
            rs.getString("aggregate_type"),
            rs.getObject("aggregate_id", UUID.class),
            rs.getString("event_type"),
            rs.getInt("schema_version"),
            rs.getString("payload_json"),
            rs.getString("correlation_id"),
            rs.getString("publish_status"),
            rs.getInt("retry_count"),
            rs.getTimestamp("next_attempt_at").toInstant(),
            rs.getTimestamp("occurred_at").toInstant(),
            publishedTs != null ? publishedTs.toInstant() : null
        );
    }
}
