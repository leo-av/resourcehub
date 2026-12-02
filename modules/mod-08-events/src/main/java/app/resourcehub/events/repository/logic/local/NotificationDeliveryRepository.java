package app.resourcehub.events.repository.logic.local;

import app.resourcehub.events.repository.base.PostgresRepository;
import app.resourcehub.events.repository.structs.StoredNotificationDispatch;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class NotificationDeliveryRepository extends PostgresRepository {

    public NotificationDeliveryRepository() {
        super();
    }

    public NotificationDeliveryRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredNotificationDispatch insertOrLoadExisting(StoredNotificationDispatch dispatch) {
        String insertSql = """
            INSERT INTO events.notification_dispatch (
                id, source_event_id, recipient_user_id, notification_type, channel_code,
                status, retry_count, created_at, sent_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (source_event_id, recipient_user_id, channel_code) DO NOTHING
            """;
        String selectSql = """
            SELECT id, source_event_id, recipient_user_id, notification_type, channel_code,
                   status, retry_count, created_at, sent_at
            FROM events.notification_dispatch
            WHERE source_event_id = ? AND recipient_user_id = ? AND channel_code = ?
            """;
        return executeTransaction(conn -> {
            try (PreparedStatement insertPs = conn.prepareStatement(insertSql)) {
                insertPs.setObject(1, dispatch.id());
                insertPs.setObject(2, dispatch.sourceEventId());
                insertPs.setObject(3, dispatch.recipientUserId());
                insertPs.setString(4, dispatch.notificationType());
                insertPs.setString(5, dispatch.channelCode());
                insertPs.setString(6, dispatch.status());
                insertPs.setInt(7, dispatch.retryCount());
                insertPs.setTimestamp(8, Timestamp.from(dispatch.createdAt()));
                if (dispatch.sentAt() != null) {
                    insertPs.setTimestamp(9, Timestamp.from(dispatch.sentAt()));
                } else {
                    insertPs.setNull(9, java.sql.Types.TIMESTAMP_WITH_TIMEZONE);
                }
                insertPs.executeUpdate();
            }
            try (PreparedStatement selectPs = conn.prepareStatement(selectSql)) {
                selectPs.setObject(1, dispatch.sourceEventId());
                selectPs.setObject(2, dispatch.recipientUserId());
                selectPs.setString(3, dispatch.channelCode());
                try (ResultSet rs = selectPs.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Notification dispatch row missing after insert/select");
                    }
                    return mapRow(rs);
                }
            }
        }, "insertOrLoadExistingNotification");
    }

    public Optional<StoredNotificationDispatch> findById(UUID dispatchId) {
        String sql = """
            SELECT id, source_event_id, recipient_user_id, notification_type, channel_code,
                   status, retry_count, created_at, sent_at
            FROM events.notification_dispatch
            WHERE id = ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, dispatchId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        return Optional.empty();
                    }
                    return Optional.of(mapRow(rs));
                }
            }
        }, "findNotificationById");
    }

    public StoredNotificationDispatch markSent(UUID dispatchId, Instant sentAt) {
        String sql = """
            UPDATE events.notification_dispatch
            SET status = 'SENT', sent_at = ?
            WHERE id = ?
            RETURNING id, source_event_id, recipient_user_id, notification_type, channel_code,
                      status, retry_count, created_at, sent_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(sentAt));
                ps.setObject(2, dispatchId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Notification dispatch not found: " + dispatchId);
                    }
                    return mapRow(rs);
                }
            }
        }, "markNotificationSent");
    }

    public StoredNotificationDispatch markRetryOrFailedPermanent(
        UUID dispatchId,
        int nextRetryCount,
        String targetStatus
    ) {
        String sql = """
            UPDATE events.notification_dispatch
            SET status = ?, retry_count = ?
            WHERE id = ?
            RETURNING id, source_event_id, recipient_user_id, notification_type, channel_code,
                      status, retry_count, created_at, sent_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, targetStatus);
                ps.setInt(2, nextRetryCount);
                ps.setObject(3, dispatchId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new IllegalStateException("Notification dispatch not found: " + dispatchId);
                    }
                    return mapRow(rs);
                }
            }
        }, "markNotificationRetryOrFailedPermanent");
    }

    private static StoredNotificationDispatch mapRow(ResultSet rs) throws SQLException {
        Timestamp sentTs = rs.getTimestamp("sent_at");
        return new StoredNotificationDispatch(
            rs.getObject("id", UUID.class),
            rs.getObject("source_event_id", UUID.class),
            rs.getObject("recipient_user_id", UUID.class),
            rs.getString("notification_type"),
            rs.getString("channel_code"),
            rs.getString("status"),
            rs.getInt("retry_count"),
            rs.getTimestamp("created_at").toInstant(),
            sentTs != null ? sentTs.toInstant() : null
        );
    }
}
