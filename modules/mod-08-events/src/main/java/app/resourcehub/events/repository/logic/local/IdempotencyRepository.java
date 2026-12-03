package app.resourcehub.events.repository.logic.local;

import app.resourcehub.events.repository.base.PostgresRepository;
import app.resourcehub.events.repository.structs.StoredIdempotentOperation;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class IdempotencyRepository extends PostgresRepository {

    public IdempotencyRepository() {
        super();
    }

    public IdempotencyRepository(DataSource dataSource) {
        super(dataSource);
    }

    public boolean tryInsertInProgress(StoredIdempotentOperation operation) {
        String sql = """
            INSERT INTO events.idempotent_operation (
                id, actor_id, operation_code, idempotency_key, payload_hash,
                response_outcome, response_body_json, created_at, expires_at
            ) VALUES (?, ?, ?, ?, ?, ?, CAST(? AS JSONB), ?, ?)
            ON CONFLICT (actor_id, operation_code, idempotency_key) DO NOTHING
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, operation.id());
                ps.setString(2, operation.actorId());
                ps.setString(3, operation.operationCode());
                ps.setString(4, operation.idempotencyKey());
                ps.setString(5, operation.payloadHash());
                ps.setString(6, operation.responseOutcome());
                ps.setString(7, operation.responseBodyJson());
                ps.setTimestamp(8, Timestamp.from(operation.createdAt()));
                ps.setTimestamp(9, Timestamp.from(operation.expiresAt()));
                return ps.executeUpdate() > 0;
            }
        }, "tryInsertInProgress");
    }

    public Optional<StoredIdempotentOperation> findByActorOpAndKey(
        String actorId,
        String operationCode,
        String idempotencyKey
    ) {
        String sql = """
            SELECT id, actor_id, operation_code, idempotency_key, payload_hash,
                   response_outcome, response_body_json::text, created_at, expires_at
            FROM events.idempotent_operation
            WHERE actor_id = ? AND operation_code = ? AND idempotency_key = ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, actorId);
                ps.setString(2, operationCode);
                ps.setString(3, idempotencyKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(mapRow(rs));
                }
            }
        }, "findByActorOpAndKey");
    }

    public boolean replaceExpiredInProgress(StoredIdempotentOperation operation, Instant now) {
        String sql = """
            UPDATE events.idempotent_operation
            SET id = ?, payload_hash = ?, response_outcome = ?, response_body_json = CAST(? AS JSONB),
                created_at = ?, expires_at = ?
            WHERE actor_id = ? AND operation_code = ? AND idempotency_key = ? AND expires_at <= ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, operation.id());
                ps.setString(2, operation.payloadHash());
                ps.setString(3, operation.responseOutcome());
                ps.setString(4, operation.responseBodyJson());
                ps.setTimestamp(5, Timestamp.from(operation.createdAt()));
                ps.setTimestamp(6, Timestamp.from(operation.expiresAt()));
                ps.setString(7, operation.actorId());
                ps.setString(8, operation.operationCode());
                ps.setString(9, operation.idempotencyKey());
                ps.setTimestamp(10, Timestamp.from(now));
                return ps.executeUpdate() > 0;
            }
        }, "replaceExpiredInProgress");
    }

    public StoredIdempotentOperation completeOperation(
        String actorId,
        String operationCode,
        String idempotencyKey,
        String responseOutcome,
        String responseBodyJson
    ) {
        String sql = """
            UPDATE events.idempotent_operation
            SET response_outcome = ?, response_body_json = CAST(? AS JSONB)
            WHERE actor_id = ? AND operation_code = ? AND idempotency_key = ?
            RETURNING id, actor_id, operation_code, idempotency_key, payload_hash,
                      response_outcome, response_body_json::text, created_at, expires_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, responseOutcome);
                ps.setString(2, responseBodyJson);
                ps.setString(3, actorId);
                ps.setString(4, operationCode);
                ps.setString(5, idempotencyKey);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Idempotent operation not found to complete");
                    }
                    return mapRow(rs);
                }
            }
        }, "completeOperation");
    }

    public void deleteInProgress(String actorId, String operationCode, String idempotencyKey) {
        String sql = """
            DELETE FROM events.idempotent_operation
            WHERE actor_id = ? AND operation_code = ? AND idempotency_key = ? AND response_outcome = 'IN_PROGRESS'
            """;
        executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, actorId);
                ps.setString(2, operationCode);
                ps.setString(3, idempotencyKey);
                ps.executeUpdate();
                return null;
            }
        }, "deleteInProgress");
    }

    public int purgeExpired(Instant cutoff) {
        String sql = "DELETE FROM events.idempotent_operation WHERE expires_at <= ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(cutoff));
                return ps.executeUpdate();
            }
        }, "purgeExpired");
    }

    private static StoredIdempotentOperation mapRow(ResultSet rs) throws SQLException {
        return new StoredIdempotentOperation(
            rs.getObject("id", UUID.class),
            rs.getString("actor_id"),
            rs.getString("operation_code"),
            rs.getString("idempotency_key"),
            rs.getString("payload_hash"),
            rs.getString("response_outcome"),
            rs.getString("response_body_json"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("expires_at").toInstant()
        );
    }
}
