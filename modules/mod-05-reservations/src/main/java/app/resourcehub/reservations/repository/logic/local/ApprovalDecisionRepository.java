package app.resourcehub.reservations.repository.logic.local;

import app.resourcehub.reservations.repository.base.PostgresRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredApprovalDecision;
import app.resourcehub.reservations.repository.structs.StoredApprovalOutcome;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class ApprovalDecisionRepository extends PostgresRepository {

    private static final String DECISION_COLUMNS = """
        id, reservation_id, approver_user_id, approver_scope, decision, reason, decided_at
        """;

    private static final String HEADER_COLUMNS = """
        id, requester_id, holder_id, origin_scope, status, pending_reason, expires_at,
        series_id, series_occurrence_index, total_amount_minor, currency_code, payment_status,
        attendance_status, attendance_marked_by_user_id, attendance_marked_at,
        cancellation_source, caused_by_block_id, version, created_at, updated_at
        """;

    private static final String LINE_COLUMNS = """
        id, reservation_id, line_number, resource_id, resource_root_id,
        start_at, end_at, requested_units, is_exclusive, status, line_amount_minor, currency_code
        """;

    public ApprovalDecisionRepository() {
        super();
    }

    public ApprovalDecisionRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredApprovalDecision insert(StoredApprovalDecision decision) {
        if (decision == null) {
            throw new ReservationsRepositoryException("Approval decision must not be null");
        }
        String sql = """
            INSERT INTO reservations.approval_decision (
                id, reservation_id, approver_user_id, approver_scope, decision, reason, decided_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
        return executeWithConnection(conn -> {
            insertInConnection(conn, sql, decision);
            return decision;
        }, "ApprovalDecisionRepository.insert");
    }

    public Optional<StoredApprovalDecision> findByReservationId(UUID reservationId) {
        String sql = "SELECT " + DECISION_COLUMNS
            + " FROM reservations.approval_decision WHERE reservation_id = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, reservationId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapDecision(rs)) : Optional.empty();
                }
            }
        }, "ApprovalDecisionRepository.findByReservationId");
    }

    public StoredApprovalOutcome executeDecisionWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        Instant now,
        String targetStatus,
        StoredApprovalDecision decision
    ) {
        if (reservationId == null || now == null || targetStatus == null || decision == null) {
            throw new ReservationsRepositoryException("reservationId, now, targetStatus and decision are mandatory");
        }
        List<UUID> sortedLocks = ReservationRepository.canonicalLockOrder(canonicalResourceRoots);
        String lockSql = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
        String selectHeaderSql = "SELECT " + HEADER_COLUMNS
            + " FROM reservations.reservation WHERE id = ? FOR UPDATE";
        String selectLinesSql = "SELECT " + LINE_COLUMNS
            + " FROM reservations.reservation_line WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        String expireSql = """
            UPDATE reservations.reservation
            SET status = 'EXPIRED',
                pending_reason = NULL,
                expires_at = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ?
            RETURNING """ + " " + HEADER_COLUMNS;
        String decideSql = """
            UPDATE reservations.reservation
            SET status = ?,
                pending_reason = NULL,
                expires_at = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ?
            RETURNING """ + " " + HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ? AND status = 'ACTIVE'
            """;
        String insertDecisionSql = """
            INSERT INTO reservations.approval_decision (
                id, reservation_id, approver_user_id, approver_scope, decision, reason, decided_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psLock = conn.prepareStatement(lockSql)) {
                    for (UUID root : sortedLocks) {
                        psLock.setString(1, root.toString());
                        psLock.execute();
                    }
                }
                StoredReservation header;
                try (PreparedStatement psHdr = conn.prepareStatement(selectHeaderSql)) {
                    psHdr.setObject(1, reservationId);
                    try (ResultSet rs = psHdr.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return new StoredApprovalOutcome(false, false, false, null, null);
                        }
                        header = mapHeader(rs);
                    }
                }
                List<StoredReservationLine> lines = loadLines(conn, selectLinesSql, reservationId);
                if (!"PENDING".equals(header.status()) || !"APPROVAL".equals(header.pendingReason())) {
                    conn.rollback();
                    return new StoredApprovalOutcome(
                        true, false, true, new StoredReservationAggregate(header, lines), null
                    );
                }
                if (header.expiresAt() != null && !now.isBefore(header.expiresAt())) {
                    StoredReservation expiredHeader;
                    try (PreparedStatement psExp = conn.prepareStatement(expireSql)) {
                        psExp.setTimestamp(1, Timestamp.from(now));
                        psExp.setObject(2, reservationId);
                        try (ResultSet rs = psExp.executeQuery()) {
                            rs.next();
                            expiredHeader = mapHeader(rs);
                        }
                    }
                    releaseLines(conn, releaseLinesSql, reservationId);
                    List<StoredReservationLine> releasedLines = loadLines(conn, selectLinesSql, reservationId);
                    conn.commit();
                    return new StoredApprovalOutcome(
                        true, true, false, new StoredReservationAggregate(expiredHeader, releasedLines), null
                    );
                }

                insertInConnection(conn, insertDecisionSql, decision);

                StoredReservation updatedHeader;
                try (PreparedStatement psDecide = conn.prepareStatement(decideSql)) {
                    psDecide.setString(1, targetStatus);
                    psDecide.setTimestamp(2, Timestamp.from(now));
                    psDecide.setObject(3, reservationId);
                    try (ResultSet rs = psDecide.executeQuery()) {
                        rs.next();
                        updatedHeader = mapHeader(rs);
                    }
                }
                if ("REJECTED".equals(targetStatus)) {
                    releaseLines(conn, releaseLinesSql, reservationId);
                }
                List<StoredReservationLine> finalLines = loadLines(conn, selectLinesSql, reservationId);
                conn.commit();
                return new StoredApprovalOutcome(
                    true, false, false, new StoredReservationAggregate(updatedHeader, finalLines), decision
                );
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ApprovalDecisionRepository.executeDecisionWithCanonicalLocks");
    }

    private static void insertInConnection(Connection conn, String sql, StoredApprovalDecision d)
        throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, d.id());
            ps.setObject(2, d.reservationId());
            ps.setObject(3, d.approverUserId());
            ps.setString(4, d.approverScope());
            ps.setString(5, d.decision());
            if (d.reason() != null) {
                ps.setString(6, d.reason());
            } else {
                ps.setNull(6, Types.VARCHAR);
            }
            ps.setTimestamp(7, Timestamp.from(d.decidedAt()));
            ps.executeUpdate();
        }
    }

    private static void releaseLines(Connection conn, String sql, UUID reservationId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, reservationId);
            ps.executeUpdate();
        }
    }

    private static List<StoredReservationLine> loadLines(Connection conn, String sql, UUID reservationId)
        throws SQLException {
        List<StoredReservationLine> lines = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lines.add(mapLine(rs));
                }
            }
        }
        return List.copyOf(lines);
    }

    private static StoredApprovalDecision mapDecision(ResultSet rs) throws SQLException {
        return new StoredApprovalDecision(
            (UUID) rs.getObject("id"),
            (UUID) rs.getObject("reservation_id"),
            (UUID) rs.getObject("approver_user_id"),
            rs.getString("approver_scope"),
            rs.getString("decision"),
            rs.getString("reason"),
            rs.getTimestamp("decided_at").toInstant()
        );
    }

    private static StoredReservation mapHeader(ResultSet rs) throws SQLException {
        Timestamp expiresAtTs = rs.getTimestamp("expires_at");
        Timestamp attendanceMarkedAtTs = rs.getTimestamp("attendance_marked_at");
        return new StoredReservation(
            (UUID) rs.getObject("id"),
            (UUID) rs.getObject("requester_id"),
            (UUID) rs.getObject("holder_id"),
            rs.getString("origin_scope"),
            rs.getString("status"),
            rs.getString("pending_reason"),
            expiresAtTs == null ? null : expiresAtTs.toInstant(),
            (UUID) rs.getObject("series_id"),
            (Integer) rs.getObject("series_occurrence_index"),
            rs.getLong("total_amount_minor"),
            rs.getString("currency_code"),
            rs.getString("payment_status"),
            rs.getString("attendance_status"),
            (UUID) rs.getObject("attendance_marked_by_user_id"),
            attendanceMarkedAtTs == null ? null : attendanceMarkedAtTs.toInstant(),
            rs.getString("cancellation_source"),
            (UUID) rs.getObject("caused_by_block_id"),
            rs.getInt("version"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }

    private static StoredReservationLine mapLine(ResultSet rs) throws SQLException {
        return new StoredReservationLine(
            (UUID) rs.getObject("id"),
            (UUID) rs.getObject("reservation_id"),
            rs.getShort("line_number"),
            (UUID) rs.getObject("resource_id"),
            (UUID) rs.getObject("resource_root_id"),
            rs.getTimestamp("start_at").toInstant(),
            rs.getTimestamp("end_at").toInstant(),
            rs.getInt("requested_units"),
            rs.getBoolean("is_exclusive"),
            rs.getString("status"),
            rs.getLong("line_amount_minor"),
            rs.getString("currency_code")
        );
    }
}
