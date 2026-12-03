package app.resourcehub.reservations.repository.logic.local;

import app.resourcehub.reservations.repository.base.PostgresRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredReservation;
import app.resourcehub.reservations.repository.structs.StoredReservationAggregate;
import app.resourcehub.reservations.repository.structs.StoredReservationLine;
import app.resourcehub.reservations.repository.structs.StoredReservationSeries;
import app.resourcehub.reservations.repository.structs.StoredSeriesBatchModifyOutcome;
import app.resourcehub.reservations.repository.structs.StoredSeriesInsertOutcome;
import app.resourcehub.shared.repository.base.SharedTransactionContext;
import java.sql.Connection;
import java.sql.Date;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Time;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import javax.sql.DataSource;

public class RecurringSeriesRepository extends PostgresRepository {

    private static final String SERIES_COLUMNS = """
        id, requester_id, holder_id, frequency_code, days_of_week_mask, conflict_policy,
        local_start_time, duration_minutes, series_start_date, series_end_date,
        requested_occurrences, created_occurrences, skipped_occurrences, created_at
        """;

    private static final String ADVISORY_LOCK_SQL = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";

    public RecurringSeriesRepository() {
        super();
    }

    public RecurringSeriesRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredSeriesInsertOutcome insertSeriesWithCanonicalLocksAndExpiration(
        List<UUID> canonicalResourceRoots,
        StoredReservationSeries series,
        List<StoredReservationAggregate> aggregates,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        Instant referenceNow,
        Runnable postLockValidator
    ) {
        if (series == null || aggregates == null || aggregates.isEmpty()) {
            throw new ReservationsRepositoryException(
                "Recurring series requires header and at least one reservation aggregate"
            );
        }
        List<UUID> sortedLockKeys = ReservationRepository.canonicalLockOrder(canonicalResourceRoots);
        String insertSeriesSql = "INSERT INTO reservations.reservation_series (" + SERIES_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertHeaderSql = "INSERT INTO reservations.reservation ("
            + ReservationRepository.HEADER_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertLineSql = "INSERT INTO reservations.reservation_line ("
            + ReservationRepository.LINE_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireCanonicalLocks(conn, sortedLockKeys);
                List<StoredReservation> expiredInline = referenceNow != null
                    ? ReservationRepository.expireStalePendingTouchingRoots(conn, sortedLockKeys, referenceNow)
                    : List.of();
                if (postLockValidator != null) {
                    SharedTransactionContext.executeWithBoundResource(conn, () -> {
                        postLockValidator.run();
                        return null;
                    });
                }

                List<StoredReservationLine> allLines = collectLines(aggregates);
                verifyHierarchyAndCapacityForBatch(
                    conn,
                    allLines,
                    Set.of(),
                    capacityByResourceId,
                    hierarchyRelatedIdsByResourceId
                );

                try (PreparedStatement psSeries = conn.prepareStatement(insertSeriesSql)) {
                    bindSeries(psSeries, series);
                    psSeries.executeUpdate();
                }
                try (PreparedStatement psHeader = conn.prepareStatement(insertHeaderSql);
                     PreparedStatement psLine = conn.prepareStatement(insertLineSql)) {
                    for (StoredReservationAggregate agg : aggregates) {
                        ReservationRepository.bindHeader(psHeader, agg.reservation());
                        psHeader.executeUpdate();
                        for (StoredReservationLine line : agg.lines()) {
                            ReservationRepository.bindLine(psLine, line);
                            psLine.executeUpdate();
                        }
                    }
                }
                conn.commit();
                return new StoredSeriesInsertOutcome(series, aggregates, expiredInline);
            } catch (SQLException ex) {
                conn.rollback();
                if ("23P01".equals(ex.getSQLState())) {
                    throw new ReservationsRepositoryException(
                        "Concurrent GiST exclusion conflict in recurring series",
                        ex,
                        "23P01"
                    );
                }
                throw ex;
            } catch (RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "RecurringSeriesRepository.insertSeriesWithCanonicalLocksAndExpiration");
    }

    public Optional<StoredReservationSeries> findSeriesById(UUID seriesId) {
        if (seriesId == null) {
            return Optional.empty();
        }
        String sql = "SELECT " + SERIES_COLUMNS + " FROM reservations.reservation_series WHERE id = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, seriesId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapSeries(rs)) : Optional.empty();
                }
            }
        }, "RecurringSeriesRepository.findSeriesById");
    }

    public List<StoredReservationAggregate> findSeriesAggregates(UUID seriesId) {
        if (seriesId == null) {
            return List.of();
        }
        String headersSql = "SELECT " + ReservationRepository.HEADER_COLUMNS
            + """
             FROM reservations.reservation
             WHERE series_id = ?
             ORDER BY series_occurrence_index ASC NULLS LAST, created_at ASC, id ASC
            """;
        String linesSql = "SELECT " + ReservationRepository.LINE_COLUMNS
            + """
             FROM reservations.reservation_line
             WHERE reservation_id = ANY(?::uuid[])
               AND status <> 'CANCELLED'
             ORDER BY reservation_id ASC, line_number ASC, id ASC
            """;
        return executeWithConnection(conn -> {
            List<StoredReservation> headers = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(headersSql)) {
                ps.setObject(1, seriesId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        headers.add(ReservationRepository.mapHeader(rs));
                    }
                }
            }
            if (headers.isEmpty()) {
                return List.of();
            }
            Map<UUID, List<StoredReservationLine>> byRes = new LinkedHashMap<>();
            UUID[] ids = new UUID[headers.size()];
            for (int i = 0; i < headers.size(); i++) {
                UUID id = headers.get(i).id();
                ids[i] = id;
                byRes.put(id, new ArrayList<>());
            }
            java.sql.Array sqlArray = conn.createArrayOf("uuid", ids);
            try (PreparedStatement ps = conn.prepareStatement(linesSql)) {
                ps.setArray(1, sqlArray);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        StoredReservationLine line = ReservationRepository.mapLine(rs);
                        List<StoredReservationLine> bucket = byRes.get(line.reservationId());
                        if (bucket != null) {
                            bucket.add(line);
                        }
                    }
                }
            } finally {
                sqlArray.free();
            }
            List<StoredReservationAggregate> result = new ArrayList<>(headers.size());
            for (StoredReservation h : headers) {
                result.add(new StoredReservationAggregate(h, List.copyOf(byRes.get(h.id()))));
            }
            return List.copyOf(result);
        }, "RecurringSeriesRepository.findSeriesAggregates");
    }

    public StoredSeriesBatchModifyOutcome cancelSeriesOccurrencesWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        List<UUID> reservationIds,
        String cancellationSource,
        Instant referenceNow
    ) {
        if (reservationIds == null || reservationIds.isEmpty()) {
            throw new ReservationsRepositoryException("reservationIds must not be empty");
        }
        List<UUID> sortedLockKeys = ReservationRepository.canonicalLockOrder(canonicalResourceRoots);
        String selectHeaderSql = "SELECT " + ReservationRepository.HEADER_COLUMNS
            + " FROM reservations.reservation WHERE id = ? FOR UPDATE";
        String selectLinesSql = "SELECT " + ReservationRepository.LINE_COLUMNS
            + " FROM reservations.reservation_line WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        String updateHeaderSql = """
            UPDATE reservations.reservation
            SET status = 'CANCELLED',
                pending_reason = NULL,
                expires_at = NULL,
                cancellation_source = ?,
                version = version + 1,
                updated_at = ?
            WHERE id = ?
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ?
              AND status = 'ACTIVE'
            """;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireCanonicalLocks(conn, sortedLockKeys);
                List<StoredReservation> expiredInline = referenceNow != null
                    ? ReservationRepository.expireStalePendingTouchingRoots(conn, sortedLockKeys, referenceNow)
                    : List.of();
                List<StoredReservationAggregate> beforeList = new ArrayList<>(reservationIds.size());
                List<StoredReservationAggregate> afterList = new ArrayList<>(reservationIds.size());

                for (UUID reservationId : reservationIds) {
                    StoredReservation beforeHeader = loadLockedHeader(conn, selectHeaderSql, reservationId);
                    if (beforeHeader == null) {
                        conn.rollback();
                        throw new ReservationsRepositoryException("Reservation not found: " + reservationId);
                    }
                    List<StoredReservationLine> beforeLines = loadLines(conn, selectLinesSql, reservationId);
                    beforeList.add(new StoredReservationAggregate(beforeHeader, beforeLines));

                    StoredReservation afterHeader;
                    try (PreparedStatement psUpd = conn.prepareStatement(updateHeaderSql)) {
                        psUpd.setString(1, cancellationSource);
                        psUpd.setTimestamp(2, Timestamp.from(referenceNow));
                        psUpd.setObject(3, reservationId);
                        try (ResultSet rs = psUpd.executeQuery()) {
                            rs.next();
                            afterHeader = ReservationRepository.mapHeader(rs);
                        }
                    }
                    try (PreparedStatement psRel = conn.prepareStatement(releaseLinesSql)) {
                        psRel.setObject(1, reservationId);
                        psRel.executeUpdate();
                    }
                    List<StoredReservationLine> afterLines = loadLines(conn, selectLinesSql, reservationId);
                    afterList.add(new StoredReservationAggregate(afterHeader, afterLines));
                }
                conn.commit();
                return new StoredSeriesBatchModifyOutcome(beforeList, afterList, expiredInline);
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "RecurringSeriesRepository.cancelSeriesOccurrencesWithCanonicalLocks");
    }

    public StoredSeriesBatchModifyOutcome modifySeriesOccurrencesWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        List<StoredReservationAggregate> updatedAggregates,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        Instant referenceNow,
        Runnable postLockValidator
    ) {
        if (updatedAggregates == null || updatedAggregates.isEmpty()) {
            throw new ReservationsRepositoryException("updatedAggregates must not be empty");
        }
        List<UUID> sortedLockKeys = ReservationRepository.canonicalLockOrder(canonicalResourceRoots);
        String selectHeaderSql = "SELECT " + ReservationRepository.HEADER_COLUMNS
            + " FROM reservations.reservation WHERE id = ? FOR UPDATE";
        String selectLinesSql = "SELECT " + ReservationRepository.LINE_COLUMNS
            + " FROM reservations.reservation_line WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        String updateHeaderSql = """
            UPDATE reservations.reservation
            SET version = version + 1,
                updated_at = ?
            WHERE id = ? AND version = ?
            RETURNING """ + " " + ReservationRepository.HEADER_COLUMNS;
        String cancelExcessLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'CANCELLED'
            WHERE reservation_id = ? AND line_number > ? AND status <> 'CANCELLED'
            """;
        String upsertLineSql = "INSERT INTO reservations.reservation_line ("
            + ReservationRepository.LINE_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
            + "ON CONFLICT (reservation_id, line_number) DO UPDATE "
            + "SET resource_id = EXCLUDED.resource_id, "
            + "resource_root_id = EXCLUDED.resource_root_id, "
            + "start_at = EXCLUDED.start_at, "
            + "end_at = EXCLUDED.end_at, "
            + "requested_units = EXCLUDED.requested_units, "
            + "is_exclusive = EXCLUDED.is_exclusive, "
            + "status = 'ACTIVE', "
            + "line_amount_minor = EXCLUDED.line_amount_minor, "
            + "currency_code = EXCLUDED.currency_code "
            + "RETURNING " + ReservationRepository.LINE_COLUMNS;

        Set<UUID> excludedIds = new HashSet<>(updatedAggregates.size());
        for (StoredReservationAggregate agg : updatedAggregates) {
            excludedIds.add(agg.reservation().id());
        }

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                acquireCanonicalLocks(conn, sortedLockKeys);
                List<StoredReservation> expiredInline = referenceNow != null
                    ? ReservationRepository.expireStalePendingTouchingRoots(conn, sortedLockKeys, referenceNow)
                    : List.of();
                if (postLockValidator != null) {
                    SharedTransactionContext.executeWithBoundResource(conn, () -> {
                        postLockValidator.run();
                        return null;
                    });
                }

                List<StoredReservationAggregate> beforeList = new ArrayList<>(updatedAggregates.size());
                for (StoredReservationAggregate agg : updatedAggregates) {
                    UUID resId = agg.reservation().id();
                    StoredReservation beforeHeader = loadLockedHeader(conn, selectHeaderSql, resId);
                    if (beforeHeader == null || beforeHeader.version() != agg.reservation().version()) {
                        conn.rollback();
                        throw new ReservationsRepositoryException(
                            "Optimistic lock or missing reservation during series modification: " + resId
                        );
                    }
                    List<StoredReservationLine> beforeLines = loadLines(conn, selectLinesSql, resId);
                    beforeList.add(new StoredReservationAggregate(beforeHeader, beforeLines));
                }

                List<StoredReservationLine> replacementLines = collectLines(updatedAggregates);
                verifyHierarchyAndCapacityForBatch(
                    conn,
                    replacementLines,
                    excludedIds,
                    capacityByResourceId,
                    hierarchyRelatedIdsByResourceId
                );

                List<StoredReservationAggregate> afterList = new ArrayList<>(updatedAggregates.size());
                for (StoredReservationAggregate target : updatedAggregates) {
                    StoredReservation hdr = target.reservation();
                    StoredReservation updatedHdr;
                    try (PreparedStatement psHdr = conn.prepareStatement(updateHeaderSql)) {
                        psHdr.setTimestamp(1, Timestamp.from(referenceNow));
                        psHdr.setObject(2, hdr.id());
                        psHdr.setInt(3, hdr.version());
                        try (ResultSet rs = psHdr.executeQuery()) {
                            if (!rs.next()) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Concurrent version update on reservation " + hdr.id()
                                );
                            }
                            updatedHdr = ReservationRepository.mapHeader(rs);
                        }
                    }
                    try (PreparedStatement psTrim = conn.prepareStatement(cancelExcessLinesSql)) {
                        psTrim.setObject(1, hdr.id());
                        psTrim.setInt(2, target.lines().size());
                        psTrim.executeUpdate();
                    }
                    List<StoredReservationLine> updatedLines = new ArrayList<>(target.lines().size());
                    try (PreparedStatement psUpsert = conn.prepareStatement(upsertLineSql)) {
                        for (StoredReservationLine line : target.lines()) {
                            ReservationRepository.bindLine(psUpsert, line);
                            try (ResultSet rs = psUpsert.executeQuery()) {
                                rs.next();
                                updatedLines.add(ReservationRepository.mapLine(rs));
                            }
                        }
                    }
                    afterList.add(new StoredReservationAggregate(updatedHdr, updatedLines));
                }
                conn.commit();
                return new StoredSeriesBatchModifyOutcome(beforeList, afterList, expiredInline);
            } catch (SQLException ex) {
                conn.rollback();
                if ("23P01".equals(ex.getSQLState())) {
                    throw new ReservationsRepositoryException(
                        "Concurrent GiST exclusion conflict in series modify",
                        ex,
                        "23P01"
                    );
                }
                throw ex;
            } catch (RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "RecurringSeriesRepository.modifySeriesOccurrencesWithCanonicalLocks");
    }

    private static void verifyHierarchyAndCapacityForBatch(
        Connection conn,
        List<StoredReservationLine> batchLines,
        Set<UUID> excludedReservationIds,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
    ) throws SQLException {
        UUID[] excludedArray = excludedReservationIds.toArray(UUID[]::new);
        String hierarchySql = excludedArray.length == 0
            ? """
                SELECT 1
                FROM reservations.reservation_line
                WHERE resource_id = ANY(?::uuid[])
                  AND status = 'ACTIVE'
                  AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                LIMIT 1
                """
            : """
                SELECT 1
                FROM reservations.reservation_line
                WHERE resource_id = ANY(?::uuid[])
                  AND status = 'ACTIVE'
                  AND NOT (reservation_id = ANY(?::uuid[]))
                  AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                LIMIT 1
                """;
        String overlapSql = excludedArray.length == 0
            ? """
                SELECT start_at, end_at, requested_units
                FROM reservations.reservation_line
                WHERE resource_id = ?
                  AND status = 'ACTIVE'
                  AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                """
            : """
                SELECT start_at, end_at, requested_units
                FROM reservations.reservation_line
                WHERE resource_id = ?
                  AND status = 'ACTIVE'
                  AND NOT (reservation_id = ANY(?::uuid[]))
                  AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                """;

        java.sql.Array sqlExcluded = excludedArray.length == 0 ? null : conn.createArrayOf("uuid", excludedArray);
        try {
            if (hierarchyRelatedIdsByResourceId != null && !hierarchyRelatedIdsByResourceId.isEmpty()) {
                try (PreparedStatement psHier = conn.prepareStatement(hierarchySql)) {
                    for (int i = 0; i < batchLines.size(); i++) {
                        StoredReservationLine line = batchLines.get(i);
                        List<UUID> relatedIds = hierarchyRelatedIdsByResourceId.get(line.resourceId());
                        if (relatedIds == null || relatedIds.isEmpty()) {
                            continue;
                        }
                        for (int j = 0; j < i; j++) {
                            StoredReservationLine prior = batchLines.get(j);
                            if (relatedIds.contains(prior.resourceId())
                                && prior.startAt().isBefore(line.endAt())
                                && line.startAt().isBefore(prior.endAt())) {
                                throw new ReservationsRepositoryException(
                                    "Hierarchy overlap within series batch on index " + i, null, "23P01", i, false
                                );
                            }
                        }
                        java.sql.Array relArr = conn.createArrayOf("uuid", relatedIds.toArray());
                        try {
                            int idx = 1;
                            psHier.setArray(idx++, relArr);
                            if (sqlExcluded != null) {
                                psHier.setArray(idx++, sqlExcluded);
                            }
                            psHier.setTimestamp(idx++, Timestamp.from(line.startAt()));
                            psHier.setTimestamp(idx, Timestamp.from(line.endAt()));
                            try (ResultSet rs = psHier.executeQuery()) {
                                if (rs.next()) {
                                    throw new ReservationsRepositoryException(
                                        "Hierarchy conflict detected on index " + i, null, "23P01", i, false
                                    );
                                }
                            }
                        } finally {
                            relArr.free();
                        }
                    }
                }
            }
            try (PreparedStatement psOverlap = conn.prepareStatement(overlapSql)) {
                for (int i = 0; i < batchLines.size(); i++) {
                    StoredReservationLine line = batchLines.get(i);
                    List<Instant> starts = new ArrayList<>();
                    List<Instant> ends = new ArrayList<>();
                    List<Integer> units = new ArrayList<>();
                    int idx = 1;
                    psOverlap.setObject(idx++, line.resourceId());
                    if (sqlExcluded != null) {
                        psOverlap.setArray(idx++, sqlExcluded);
                    }
                    psOverlap.setTimestamp(idx++, Timestamp.from(line.startAt()));
                    psOverlap.setTimestamp(idx, Timestamp.from(line.endAt()));
                    try (ResultSet rs = psOverlap.executeQuery()) {
                        while (rs.next()) {
                            starts.add(rs.getTimestamp("start_at").toInstant());
                            ends.add(rs.getTimestamp("end_at").toInstant());
                            units.add(rs.getInt("requested_units"));
                        }
                    }
                    for (int j = 0; j < i; j++) {
                        StoredReservationLine prior = batchLines.get(j);
                        if (prior.resourceId().equals(line.resourceId())
                            && prior.startAt().isBefore(line.endAt())
                            && line.startAt().isBefore(prior.endAt())) {
                            starts.add(prior.startAt());
                            ends.add(prior.endAt());
                            units.add(prior.requestedUnits());
                        }
                    }
                    Integer capacity = capacityByResourceId == null ? null : capacityByResourceId.get(line.resourceId());
                    if (capacity == null || capacity <= 1) {
                        if (capacity != null && line.requestedUnits() > capacity) {
                            throw new ReservationsRepositoryException(
                                "Requested units exceed resource capacity on index " + i, null, null, i, true
                            );
                        }
                        if (!starts.isEmpty()) {
                            throw new ReservationsRepositoryException(
                                "Booking conflict detected on index " + i, null, "23P01", i, false
                            );
                        }
                    } else {
                        int peak = ReservationRepository.peakOccupancyUnits(
                            starts, ends, units, line.startAt(), line.endAt()
                        );
                        if (peak + line.requestedUnits() > capacity) {
                            throw new ReservationsRepositoryException(
                                "Booking capacity exceeded on index " + i, null, null, i, true
                            );
                        }
                    }
                }
            }
        } finally {
            if (sqlExcluded != null) {
                sqlExcluded.free();
            }
        }
    }

    private static List<StoredReservationLine> collectLines(List<StoredReservationAggregate> aggregates) {
        List<StoredReservationLine> out = new ArrayList<>();
        for (StoredReservationAggregate agg : aggregates) {
            out.addAll(agg.lines());
        }
        return out;
    }

    private static void acquireCanonicalLocks(Connection conn, List<UUID> sortedLockKeys) throws SQLException {
        try (PreparedStatement psLock = conn.prepareStatement(ADVISORY_LOCK_SQL)) {
            for (UUID key : sortedLockKeys) {
                psLock.setString(1, key.toString());
                psLock.execute();
            }
        }
    }

    private static StoredReservation loadLockedHeader(
        Connection conn,
        String selectHeaderSql,
        UUID reservationId
    ) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(selectHeaderSql)) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? ReservationRepository.mapHeader(rs) : null;
            }
        }
    }

    private static List<StoredReservationLine> loadLines(
        Connection conn,
        String selectLinesSql,
        UUID reservationId
    ) throws SQLException {
        List<StoredReservationLine> list = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(selectLinesSql)) {
            ps.setObject(1, reservationId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    list.add(ReservationRepository.mapLine(rs));
                }
            }
        }
        return List.copyOf(list);
    }

    private static void bindSeries(PreparedStatement ps, StoredReservationSeries s) throws SQLException {
        ps.setObject(1, s.id());
        ps.setObject(2, s.requesterId());
        ps.setObject(3, s.holderId());
        ps.setString(4, s.frequencyCode());
        if (s.daysOfWeekMask() != null) {
            ps.setString(5, s.daysOfWeekMask());
        } else {
            ps.setNull(5, Types.VARCHAR);
        }
        ps.setString(6, s.conflictPolicy());
        ps.setTime(7, Time.valueOf(s.localStartTime()));
        ps.setInt(8, s.durationMinutes());
        ps.setDate(9, Date.valueOf(s.seriesStartDate()));
        ps.setDate(10, Date.valueOf(s.seriesEndDate()));
        ps.setInt(11, s.requestedOccurrences());
        ps.setInt(12, s.createdOccurrences());
        ps.setInt(13, s.skippedOccurrences());
        ps.setTimestamp(14, Timestamp.from(s.createdAt()));
    }

    private static StoredReservationSeries mapSeries(ResultSet rs) throws SQLException {
        return new StoredReservationSeries(
            rs.getObject("id", UUID.class),
            rs.getObject("requester_id", UUID.class),
            rs.getObject("holder_id", UUID.class),
            rs.getString("frequency_code"),
            rs.getString("days_of_week_mask"),
            rs.getString("conflict_policy"),
            rs.getTime("local_start_time").toLocalTime(),
            rs.getInt("duration_minutes"),
            rs.getDate("series_start_date").toLocalDate(),
            rs.getDate("series_end_date").toLocalDate(),
            rs.getInt("requested_occurrences"),
            rs.getInt("created_occurrences"),
            rs.getInt("skipped_occurrences"),
            rs.getTimestamp("created_at").toInstant()
        );
    }
}
