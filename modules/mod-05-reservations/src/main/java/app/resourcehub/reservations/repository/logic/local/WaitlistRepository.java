package app.resourcehub.reservations.repository.logic.local;

import app.resourcehub.reservations.repository.base.PostgresRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredWaitlistAcceptOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistCancelOutcome;
import app.resourcehub.reservations.repository.structs.StoredWaitlistEntry;
import app.resourcehub.reservations.repository.structs.StoredWaitlistExpiredOffer;
import app.resourcehub.shared.repository.base.SharedTransactionContext;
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

public class WaitlistRepository extends PostgresRepository {

    private static final String WAITLIST_COLUMNS = """
        id, resource_id, holder_id, requester_id, start_at, end_at, requested_units,
        priority_score, promotion_mode, status, offered_reservation_id, offer_expires_at,
        created_at, updated_at
        """;

    private static final String ADVISORY_LOCK_SQL = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";

    public WaitlistRepository() {
        super();
    }

    public WaitlistRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredWaitlistEntry insertWithCanonicalLock(
        UUID canonicalRootId,
        StoredWaitlistEntry entry,
        Instant now,
        Runnable postLockValidator
    ) {
        if (entry == null) {
            throw new ReservationsRepositoryException("Waitlist entry must not be null");
        }
        List<UUID> sortedLocks = ReservationRepository.canonicalLockOrder(
            canonicalRootId != null ? List.of(canonicalRootId) : List.of()
        );
        String insertSql = "INSERT INTO reservations.waitlist_entry (" + WAITLIST_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireLocks(conn, sortedLocks);
                if (now != null) {
                    ReservationRepository.expireStalePendingTouchingRoots(conn, sortedLocks, now);
                    expireStaleOffersInConn(conn, entry.resourceId(), now);
                }
                if (postLockValidator != null) {
                    SharedTransactionContext.executeWithBoundResource(conn, () -> {
                        postLockValidator.run();
                        return null;
                    });
                }
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    bindEntry(ps, entry);
                    ps.executeUpdate();
                }
                conn.commit();
                return entry;
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "WaitlistRepository.insertWithCanonicalLock");
    }

    public Optional<StoredWaitlistEntry> findById(UUID entryId) {
        if (entryId == null) {
            return Optional.empty();
        }
        String sql = "SELECT " + WAITLIST_COLUMNS + " FROM reservations.waitlist_entry WHERE id = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, entryId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapEntry(rs)) : Optional.empty();
                }
            }
        }, "WaitlistRepository.findById");
    }

    public List<StoredWaitlistEntry> findByHolderId(UUID holderId) {
        if (holderId == null) {
            return List.of();
        }
        String sql = "SELECT " + WAITLIST_COLUMNS
            + " FROM reservations.waitlist_entry WHERE holder_id = ? ORDER BY created_at DESC, id DESC";
        return executeWithConnection(conn -> queryList(conn, sql, holderId), "WaitlistRepository.findByHolderId");
    }

    public List<StoredWaitlistEntry> findByResourceId(UUID resourceId) {
        if (resourceId == null) {
            return List.of();
        }
        String sql = "SELECT " + WAITLIST_COLUMNS
            + " FROM reservations.waitlist_entry WHERE resource_id = ? "
            + "ORDER BY priority_score DESC, created_at ASC, id ASC";
        return executeWithConnection(conn -> queryList(conn, sql, resourceId), "WaitlistRepository.findByResourceId");
    }

    public int countActiveOverlapping(UUID resourceId, Instant startAt, Instant endAt) {
        String sql = """
            SELECT COUNT(*)
            FROM reservations.waitlist_entry
            WHERE resource_id = ?
              AND status = 'ACTIVA'
              AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                ps.setTimestamp(2, Timestamp.from(startAt));
                ps.setTimestamp(3, Timestamp.from(endAt));
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getInt(1);
                }
            }
        }, "WaitlistRepository.countActiveOverlapping");
    }

    public List<StoredWaitlistEntry> findOrderedActiveCandidatesOverlapping(
        UUID resourceId,
        Instant startAt,
        Instant endAt
    ) {
        String sql = "SELECT " + WAITLIST_COLUMNS
            + """
             FROM reservations.waitlist_entry
             WHERE resource_id = ?
               AND status = 'ACTIVA'
               AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
             ORDER BY priority_score DESC, created_at ASC, id ASC
            """;
        return executeWithConnection(conn -> {
            List<StoredWaitlistEntry> list = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                ps.setTimestamp(2, Timestamp.from(startAt));
                ps.setTimestamp(3, Timestamp.from(endAt));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        list.add(mapEntry(rs));
                    }
                }
            }
            return List.copyOf(list);
        }, "WaitlistRepository.findOrderedActiveCandidatesOverlapping");
    }

    public List<StoredWaitlistExpiredOffer> expireStaleOffers(UUID resourceId, Instant now) {
        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                List<StoredWaitlistExpiredOffer> expired = expireStaleOffersInConn(conn, resourceId, now);
                conn.commit();
                return expired;
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "WaitlistRepository.expireStaleOffers");
    }

    public List<StoredWaitlistExpiredOffer> findExpiredOfferedPendingCleanup(Instant now) {
        return expireStaleOffers(null, now);
    }

    public StoredWaitlistEntry promoteCandidateToReservationWithCanonicalLock(
        UUID canonicalRootId,
        UUID entryId,
        String targetEntryStatus,
        Instant offerExpiresAt,
        StoredReservation header,
        StoredReservationLine line,
        List<UUID> hierarchyRelatedIds,
        int resourceCapacity,
        Instant now
    ) {
        List<UUID> sortedLocks = ReservationRepository.canonicalLockOrder(
            canonicalRootId != null ? List.of(canonicalRootId) : List.of()
        );
        String selectEntrySql = "SELECT " + WAITLIST_COLUMNS
            + " FROM reservations.waitlist_entry WHERE id = ? FOR UPDATE";
        String hierarchyOverlapSql = """
            SELECT 1
            FROM reservations.reservation_line
            WHERE resource_id = ANY(?::uuid[])
              AND status = 'ACTIVE'
              AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            LIMIT 1
            """;
        String overlapSql = """
            SELECT start_at, end_at, requested_units
            FROM reservations.reservation_line
            WHERE resource_id = ?
              AND status = 'ACTIVE'
              AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            """;
        String insertHeaderSql = "INSERT INTO reservations.reservation ("
            + ReservationRepository.HEADER_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertLineSql = "INSERT INTO reservations.reservation_line ("
            + ReservationRepository.LINE_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String updateEntrySql = """
            UPDATE reservations.waitlist_entry
            SET status = ?,
                offered_reservation_id = ?,
                offer_expires_at = ?,
                updated_at = ?
            WHERE id = ? AND status = 'ACTIVA'
            RETURNING """ + " " + WAITLIST_COLUMNS;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireLocks(conn, sortedLocks);
                ReservationRepository.expireStalePendingTouchingRoots(conn, sortedLocks, now);
                expireStaleOffersInConn(conn, line.resourceId(), now);

                StoredWaitlistEntry currentEntry;
                try (PreparedStatement psEntry = conn.prepareStatement(selectEntrySql)) {
                    psEntry.setObject(1, entryId);
                    try (ResultSet rs = psEntry.executeQuery()) {
                        currentEntry = rs.next() ? mapEntry(rs) : null;
                    }
                }
                if (currentEntry == null || !"ACTIVA".equals(currentEntry.status())) {
                    conn.rollback();
                    throw new ReservationsRepositoryException("Waitlist entry is no longer ACTIVA: " + entryId);
                }

                if (hierarchyRelatedIds != null && !hierarchyRelatedIds.isEmpty()) {
                    java.sql.Array relArray = conn.createArrayOf("uuid", hierarchyRelatedIds.toArray());
                    try (PreparedStatement psHier = conn.prepareStatement(hierarchyOverlapSql)) {
                        psHier.setArray(1, relArray);
                        psHier.setTimestamp(2, Timestamp.from(line.startAt()));
                        psHier.setTimestamp(3, Timestamp.from(line.endAt()));
                        try (ResultSet rs = psHier.executeQuery()) {
                            if (rs.next()) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Hierarchy conflict during waitlist promotion", null, "23P01", 0, false
                                );
                            }
                        }
                    } finally {
                        relArray.free();
                    }
                }

                List<Instant> starts = new ArrayList<>();
                List<Instant> ends = new ArrayList<>();
                List<Integer> units = new ArrayList<>();
                try (PreparedStatement psOverlap = conn.prepareStatement(overlapSql)) {
                    psOverlap.setObject(1, line.resourceId());
                    psOverlap.setTimestamp(2, Timestamp.from(line.startAt()));
                    psOverlap.setTimestamp(3, Timestamp.from(line.endAt()));
                    try (ResultSet rs = psOverlap.executeQuery()) {
                        while (rs.next()) {
                            starts.add(rs.getTimestamp("start_at").toInstant());
                            ends.add(rs.getTimestamp("end_at").toInstant());
                            units.add(rs.getInt("requested_units"));
                        }
                    }
                }
                if (resourceCapacity <= 1) {
                    if (!starts.isEmpty()) {
                        conn.rollback();
                        throw new ReservationsRepositoryException(
                            "Slot conflict during waitlist promotion", null, "23P01", 0, false
                        );
                    }
                } else {
                    int peak = ReservationRepository.peakOccupancyUnits(
                        starts, ends, units, line.startAt(), line.endAt()
                    );
                    if (peak + line.requestedUnits() > resourceCapacity) {
                        conn.rollback();
                        throw new ReservationsRepositoryException(
                            "Insufficient capacity during waitlist promotion", null, null, 0, true
                        );
                    }
                }

                try (PreparedStatement psHdr = conn.prepareStatement(insertHeaderSql)) {
                    ReservationRepository.bindHeader(psHdr, header);
                    psHdr.executeUpdate();
                }
                try (PreparedStatement psLine = conn.prepareStatement(insertLineSql)) {
                    ReservationRepository.bindLine(psLine, line);
                    psLine.executeUpdate();
                }
                StoredWaitlistEntry updatedEntry;
                try (PreparedStatement psUpd = conn.prepareStatement(updateEntrySql)) {
                    psUpd.setString(1, targetEntryStatus);
                    psUpd.setObject(2, header.id());
                    if (offerExpiresAt != null) {
                        psUpd.setTimestamp(3, Timestamp.from(offerExpiresAt));
                    } else {
                        psUpd.setNull(3, Types.TIMESTAMP_WITH_TIMEZONE);
                    }
                    psUpd.setTimestamp(4, Timestamp.from(now));
                    psUpd.setObject(5, entryId);
                    try (ResultSet rs = psUpd.executeQuery()) {
                        rs.next();
                        updatedEntry = mapEntry(rs);
                    }
                }
                conn.commit();
                return updatedEntry;
            } catch (SQLException ex) {
                conn.rollback();
                if ("23P01".equals(ex.getSQLState())) {
                    throw new ReservationsRepositoryException(
                        "Concurrent GiST exclusion during waitlist promotion", ex, "23P01", 0, false
                    );
                }
                throw ex;
            } catch (RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "WaitlistRepository.promoteCandidateToReservationWithCanonicalLock");
    }

    public void markEntryDiscarded(UUID entryId, Instant now) {
        String sql = """
            UPDATE reservations.waitlist_entry
            SET status = 'RETIRADA',
                updated_at = ?
            WHERE id = ? AND status IN ('ACTIVA', 'OFRECIDA')
            """;
        executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setTimestamp(1, Timestamp.from(now));
                ps.setObject(2, entryId);
                ps.executeUpdate();
            }
            return null;
        }, "WaitlistRepository.markEntryDiscarded");
    }

    public StoredWaitlistAcceptOutcome acceptOfferWithCanonicalLock(
        UUID canonicalRootId,
        UUID entryId,
        Instant now
    ) {
        List<UUID> sortedLocks = ReservationRepository.canonicalLockOrder(
            canonicalRootId != null ? List.of(canonicalRootId) : List.of()
        );
        String selectEntrySql = "SELECT " + WAITLIST_COLUMNS
            + " FROM reservations.waitlist_entry WHERE id = ? FOR UPDATE";
        String selectHeaderSql = "SELECT " + ReservationRepository.HEADER_COLUMNS
            + " FROM reservations.reservation WHERE id = ? FOR UPDATE";
        String selectLinesSql = "SELECT " + ReservationRepository.LINE_COLUMNS
            + " FROM reservations.reservation_line WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        String confirmHeaderSql = """
            UPDATE reservations.reservation
            SET status = 'CONFIRMED',
                pending_reason = NULL,
                expires_at = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String acceptEntrySql = """
            UPDATE reservations.waitlist_entry
            SET status = 'ACEPTADA',
                updated_at = ?
            WHERE id = ? AND status = 'OFRECIDA'
            RETURNING """ + " " + WAITLIST_COLUMNS;
        String expireEntrySql = """
            UPDATE reservations.waitlist_entry
            SET status = 'CADUCADA',
                updated_at = ?
            WHERE id = ? AND status = 'OFRECIDA'
            RETURNING """ + " " + WAITLIST_COLUMNS;
        String expireResSql = """
            UPDATE reservations.reservation
            SET status = 'EXPIRED',
                pending_reason = NULL,
                expires_at = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ? AND status = 'ACTIVE'
            """;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireLocks(conn, sortedLocks);
                StoredWaitlistEntry entry;
                try (PreparedStatement ps = conn.prepareStatement(selectEntrySql)) {
                    ps.setObject(1, entryId);
                    try (ResultSet rs = ps.executeQuery()) {
                        entry = rs.next() ? mapEntry(rs) : null;
                    }
                }
                if (entry == null) {
                    conn.rollback();
                    return new StoredWaitlistAcceptOutcome(false, false, false, null, null, null);
                }
                if (!"OFRECIDA".equals(entry.status()) || entry.offeredReservationId() == null) {
                    conn.rollback();
                    return new StoredWaitlistAcceptOutcome(true, false, true, entry, null, null);
                }

                StoredReservation beforeHeader = loadHeader(conn, selectHeaderSql, entry.offeredReservationId());
                List<StoredReservationLine> lines = loadLines(conn, selectLinesSql, entry.offeredReservationId());
                if (entry.offerExpiresAt() != null && !now.isBefore(entry.offerExpiresAt())) {
                    StoredWaitlistEntry expiredEntry;
                    try (PreparedStatement psExp = conn.prepareStatement(expireEntrySql)) {
                        psExp.setTimestamp(1, Timestamp.from(now));
                        psExp.setObject(2, entryId);
                        try (ResultSet rs = psExp.executeQuery()) {
                            rs.next();
                            expiredEntry = mapEntry(rs);
                        }
                    }
                    StoredReservation expiredHeader = null;
                    if (beforeHeader != null && "PENDING".equals(beforeHeader.status())) {
                        try (PreparedStatement psRes = conn.prepareStatement(expireResSql)) {
                            psRes.setTimestamp(1, Timestamp.from(now));
                            psRes.setObject(2, entry.offeredReservationId());
                            try (ResultSet rs = psRes.executeQuery()) {
                                if (rs.next()) {
                                    expiredHeader = ReservationRepository.mapHeader(rs);
                                }
                            }
                        }
                        try (PreparedStatement psRel = conn.prepareStatement(releaseLinesSql)) {
                            psRel.setObject(1, entry.offeredReservationId());
                            psRel.executeUpdate();
                        }
                    }
                    conn.commit();
                    List<StoredReservationLine> releasedLines = loadLinesReadOnly(
                        conn, selectLinesSql, entry.offeredReservationId()
                    );
                    return new StoredWaitlistAcceptOutcome(
                        true,
                        true,
                        false,
                        expiredEntry,
                        beforeHeader != null ? new StoredReservationAggregate(beforeHeader, lines) : null,
                        expiredHeader != null ? new StoredReservationAggregate(expiredHeader, releasedLines) : null
                    );
                }

                if (beforeHeader == null || !"PENDING".equals(beforeHeader.status())) {
                    conn.rollback();
                    return new StoredWaitlistAcceptOutcome(true, false, true, entry, null, null);
                }
                StoredReservation confirmedHeader;
                try (PreparedStatement psConf = conn.prepareStatement(confirmHeaderSql)) {
                    psConf.setTimestamp(1, Timestamp.from(now));
                    psConf.setObject(2, entry.offeredReservationId());
                    try (ResultSet rs = psConf.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return new StoredWaitlistAcceptOutcome(true, false, true, entry, null, null);
                        }
                        confirmedHeader = ReservationRepository.mapHeader(rs);
                    }
                }
                StoredWaitlistEntry acceptedEntry;
                try (PreparedStatement psAcc = conn.prepareStatement(acceptEntrySql)) {
                    psAcc.setTimestamp(1, Timestamp.from(now));
                    psAcc.setObject(2, entryId);
                    try (ResultSet rs = psAcc.executeQuery()) {
                        rs.next();
                        acceptedEntry = mapEntry(rs);
                    }
                }
                conn.commit();
                return new StoredWaitlistAcceptOutcome(
                    true,
                    false,
                    false,
                    acceptedEntry,
                    new StoredReservationAggregate(beforeHeader, lines),
                    new StoredReservationAggregate(confirmedHeader, lines)
                );
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "WaitlistRepository.acceptOfferWithCanonicalLock");
    }

    public StoredWaitlistCancelOutcome cancelEntryWithCanonicalLock(
        UUID canonicalRootId,
        UUID entryId,
        String cancellationSource,
        Instant now
    ) {
        List<UUID> sortedLocks = ReservationRepository.canonicalLockOrder(
            canonicalRootId != null ? List.of(canonicalRootId) : List.of()
        );
        String selectEntrySql = "SELECT " + WAITLIST_COLUMNS
            + " FROM reservations.waitlist_entry WHERE id = ? FOR UPDATE";
        String selectHeaderSql = "SELECT " + ReservationRepository.HEADER_COLUMNS
            + " FROM reservations.reservation WHERE id = ? FOR UPDATE";
        String selectLinesSql = "SELECT " + ReservationRepository.LINE_COLUMNS
            + " FROM reservations.reservation_line WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        String cancelResSql = """
            UPDATE reservations.reservation
            SET status = 'CANCELLED',
                pending_reason = NULL,
                expires_at = NULL,
                cancellation_source = ?,
                version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ? AND status = 'ACTIVE'
            """;
        String withdrawSql = """
            UPDATE reservations.waitlist_entry
            SET status = 'RETIRADA',
                updated_at = ?
            WHERE id = ? AND status IN ('ACTIVA', 'OFRECIDA')
            RETURNING """ + " " + WAITLIST_COLUMNS;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireLocks(conn, sortedLocks);
                StoredWaitlistEntry entry;
                try (PreparedStatement ps = conn.prepareStatement(selectEntrySql)) {
                    ps.setObject(1, entryId);
                    try (ResultSet rs = ps.executeQuery()) {
                        entry = rs.next() ? mapEntry(rs) : null;
                    }
                }
                if (entry == null) {
                    conn.rollback();
                    return new StoredWaitlistCancelOutcome(false, false, null, null, null);
                }
                if (!"ACTIVA".equals(entry.status()) && !"OFRECIDA".equals(entry.status())) {
                    conn.rollback();
                    return new StoredWaitlistCancelOutcome(true, true, entry, null, null);
                }

                StoredReservationAggregate beforeRel = null;
                StoredReservationAggregate afterRel = null;
                if ("OFRECIDA".equals(entry.status()) && entry.offeredReservationId() != null) {
                    StoredReservation beforeHdr = loadHeader(conn, selectHeaderSql, entry.offeredReservationId());
                    if (beforeHdr != null && "PENDING".equals(beforeHdr.status())) {
                        List<StoredReservationLine> beforeLines = loadLines(
                            conn, selectLinesSql, entry.offeredReservationId()
                        );
                        beforeRel = new StoredReservationAggregate(beforeHdr, beforeLines);
                        StoredReservation afterHdr;
                        try (PreparedStatement psCan = conn.prepareStatement(cancelResSql)) {
                            psCan.setString(1, cancellationSource);
                            psCan.setTimestamp(2, Timestamp.from(now));
                            psCan.setObject(3, entry.offeredReservationId());
                            try (ResultSet rs = psCan.executeQuery()) {
                                afterHdr = rs.next() ? ReservationRepository.mapHeader(rs) : null;
                            }
                        }
                        try (PreparedStatement psRel = conn.prepareStatement(releaseLinesSql)) {
                            psRel.setObject(1, entry.offeredReservationId());
                            psRel.executeUpdate();
                        }
                        if (afterHdr != null) {
                            List<StoredReservationLine> released = loadLines(
                                conn, selectLinesSql, entry.offeredReservationId()
                            );
                            afterRel = new StoredReservationAggregate(afterHdr, released);
                        }
                    }
                }

                StoredWaitlistEntry withdrawn;
                try (PreparedStatement psW = conn.prepareStatement(withdrawSql)) {
                    psW.setTimestamp(1, Timestamp.from(now));
                    psW.setObject(2, entryId);
                    try (ResultSet rs = psW.executeQuery()) {
                        rs.next();
                        withdrawn = mapEntry(rs);
                    }
                }
                conn.commit();
                return new StoredWaitlistCancelOutcome(true, false, withdrawn, beforeRel, afterRel);
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "WaitlistRepository.cancelEntryWithCanonicalLock");
    }

    private static List<StoredWaitlistExpiredOffer> expireStaleOffersInConn(
        Connection conn,
        UUID resourceId,
        Instant now
    ) throws SQLException {
        String selectExpiredSql = resourceId != null
            ? "SELECT " + WAITLIST_COLUMNS
                + " FROM reservations.waitlist_entry "
                + "WHERE resource_id = ? AND status = 'OFRECIDA' AND offer_expires_at <= ? "
                + "ORDER BY created_at ASC, id ASC FOR UPDATE"
            : "SELECT " + WAITLIST_COLUMNS
                + " FROM reservations.waitlist_entry "
                + "WHERE status = 'OFRECIDA' AND offer_expires_at <= ? "
                + "ORDER BY offer_expires_at ASC, id ASC FOR UPDATE";
        String updateEntrySql = """
            UPDATE reservations.waitlist_entry
            SET status = 'CADUCADA',
                updated_at = ?
            WHERE id = ? AND status = 'OFRECIDA'
            RETURNING """ + " " + WAITLIST_COLUMNS;
        String expireResSql = """
            UPDATE reservations.reservation
            SET status = 'EXPIRED',
                pending_reason = NULL,
                expires_at = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ? AND status = 'PENDING'
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ? AND status = 'ACTIVE'
            """;

        List<StoredWaitlistEntry> stale = new ArrayList<>();
        try (PreparedStatement psSel = conn.prepareStatement(selectExpiredSql)) {
            int idx = 1;
            if (resourceId != null) {
                psSel.setObject(idx++, resourceId);
            }
            psSel.setTimestamp(idx, Timestamp.from(now));
            try (ResultSet rs = psSel.executeQuery()) {
                while (rs.next()) {
                    stale.add(mapEntry(rs));
                }
            }
        }
        if (stale.isEmpty()) {
            return List.of();
        }

        List<StoredWaitlistExpiredOffer> out = new ArrayList<>(stale.size());
        Timestamp tsNow = Timestamp.from(now);
        for (StoredWaitlistEntry e : stale) {
            StoredWaitlistEntry expiredEntry;
            try (PreparedStatement psUpd = conn.prepareStatement(updateEntrySql)) {
                psUpd.setTimestamp(1, tsNow);
                psUpd.setObject(2, e.id());
                try (ResultSet rs = psUpd.executeQuery()) {
                    expiredEntry = rs.next() ? mapEntry(rs) : e;
                }
            }
            StoredReservation expiredRes = null;
            if (e.offeredReservationId() != null) {
                try (PreparedStatement psRes = conn.prepareStatement(expireResSql)) {
                    psRes.setTimestamp(1, tsNow);
                    psRes.setObject(2, e.offeredReservationId());
                    try (ResultSet rs = psRes.executeQuery()) {
                        if (rs.next()) {
                            expiredRes = ReservationRepository.mapHeader(rs);
                        }
                    }
                }
                if (expiredRes != null) {
                    try (PreparedStatement psRel = conn.prepareStatement(releaseLinesSql)) {
                        psRel.setObject(1, e.offeredReservationId());
                        psRel.executeUpdate();
                    }
                }
            }
            out.add(new StoredWaitlistExpiredOffer(expiredEntry, expiredRes));
        }
        return List.copyOf(out);
    }

    private static List<StoredWaitlistEntry> queryList(
        Connection conn,
        String sql,
        UUID param
    ) throws SQLException {
        List<StoredWaitlistEntry> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, param);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(mapEntry(rs));
                }
            }
        }
        return List.copyOf(list);
    }

    private static void acquireLocks(Connection conn, List<UUID> sortedLocks) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(ADVISORY_LOCK_SQL)) {
            for (UUID lockKey : sortedLocks) {
                ps.setString(1, lockKey.toString());
                ps.execute();
            }
        }
    }

    private static StoredReservation loadHeader(Connection conn, String sql, UUID id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? ReservationRepository.mapHeader(rs) : null;
            }
        }
    }

    private static List<StoredReservationLine> loadLines(Connection conn, String sql, UUID resId) throws SQLException {
        List<StoredReservationLine> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, resId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(ReservationRepository.mapLine(rs));
                }
            }
        }
        return List.copyOf(list);
    }

    private static List<StoredReservationLine> loadLinesReadOnly(
        Connection conn,
        String sql,
        UUID resId
    ) throws SQLException {
        return loadLines(conn, sql, resId);
    }

    private static void bindEntry(PreparedStatement ps, StoredWaitlistEntry e) throws SQLException {
        ps.setObject(1, e.id());
        ps.setObject(2, e.resourceId());
        ps.setObject(3, e.holderId());
        ps.setObject(4, e.requesterId());
        ps.setTimestamp(5, Timestamp.from(e.startAt()));
        ps.setTimestamp(6, Timestamp.from(e.endAt()));
        ps.setInt(7, e.requestedUnits());
        ps.setInt(8, e.priorityScore());
        ps.setString(9, e.promotionMode());
        ps.setString(10, e.status());
        if (e.offeredReservationId() != null) {
            ps.setObject(11, e.offeredReservationId());
        } else {
            ps.setNull(11, Types.OTHER);
        }
        if (e.offerExpiresAt() != null) {
            ps.setTimestamp(12, Timestamp.from(e.offerExpiresAt()));
        } else {
            ps.setNull(12, Types.TIMESTAMP_WITH_TIMEZONE);
        }
        ps.setTimestamp(13, Timestamp.from(e.createdAt()));
        ps.setTimestamp(14, Timestamp.from(e.updatedAt()));
    }

    private static StoredWaitlistEntry mapEntry(ResultSet rs) throws SQLException {
        Timestamp offerExpTs = rs.getTimestamp("offer_expires_at");
        return new StoredWaitlistEntry(
            rs.getObject("id", UUID.class),
            rs.getObject("resource_id", UUID.class),
            rs.getObject("holder_id", UUID.class),
            rs.getObject("requester_id", UUID.class),
            rs.getTimestamp("start_at").toInstant(),
            rs.getTimestamp("end_at").toInstant(),
            rs.getInt("requested_units"),
            rs.getInt("priority_score"),
            rs.getString("promotion_mode"),
            rs.getString("status"),
            rs.getObject("offered_reservation_id", UUID.class),
            offerExpTs != null ? offerExpTs.toInstant() : null,
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }
}
