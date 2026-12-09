package app.resourcehub.reservations.repository.logic.local;

import app.resourcehub.reservations.repository.base.PostgresRepository;
import app.resourcehub.reservations.repository.structs.ReservationsRepositoryException;
import app.resourcehub.reservations.repository.structs.StoredCancelledTransition;
import app.resourcehub.reservations.repository.structs.StoredInsertWithInlineExpirationOutcome;
import app.resourcehub.reservations.repository.structs.StoredModifyWithInlineExpirationOutcome;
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
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class ReservationRepository extends PostgresRepository {

    static final String HEADER_COLUMNS = """
        id, requester_id, holder_id, origin_scope, status, pending_reason, expires_at,
        series_id, series_occurrence_index, total_amount_minor, currency_code, payment_status,
        attendance_status, attendance_marked_by_user_id, attendance_marked_at,
        cancellation_source, caused_by_block_id, version, created_at, updated_at
        """;

    static final String LINE_COLUMNS = """
        id, reservation_id, line_number, resource_id, resource_root_id,
        start_at, end_at, requested_units, is_exclusive, status, line_amount_minor, currency_code
        """;

    private static final String RL_LINE_COLUMNS = """
        rl.id, rl.reservation_id, rl.line_number, rl.resource_id, rl.resource_root_id,
        rl.start_at, rl.end_at, rl.requested_units, rl.is_exclusive, rl.status,
        rl.line_amount_minor, rl.currency_code
        """;

    public ReservationRepository() {
        super();
    }

    public ReservationRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredReservationAggregate insertAggregate(StoredReservation header, List<StoredReservationLine> lines) {
        if (header == null || lines == null || lines.isEmpty()) {
            throw new ReservationsRepositoryException("Reservation aggregate requires header and at least one line");
        }
        String insertHeaderSql = "INSERT INTO reservations.reservation (" + HEADER_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertLineSql = "INSERT INTO reservations.reservation_line (" + LINE_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psHeader = conn.prepareStatement(insertHeaderSql)) {
                    bindHeader(psHeader, header);
                    psHeader.executeUpdate();
                }
                try (PreparedStatement psLine = conn.prepareStatement(insertLineSql)) {
                    for (StoredReservationLine line : lines) {
                        bindLine(psLine, line);
                        psLine.executeUpdate();
                    }
                }
                conn.commit();
                return new StoredReservationAggregate(header, List.copyOf(lines));
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.insertAggregate");
    }

    public StoredReservationAggregate insertAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines
    ) {
        return insertAggregateWithCanonicalLocks(canonicalResourceRoots, header, lines, Map.of());
    }

    public StoredReservationAggregate insertAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines,
        Map<UUID, Integer> capacityByResourceId
    ) {
        return insertAggregateWithCanonicalLocks(
            canonicalResourceRoots,
            header,
            lines,
            capacityByResourceId,
            Map.of()
        );
    }

    public StoredReservationAggregate insertAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
    ) {
        return insertAggregateWithCanonicalLocks(
            canonicalResourceRoots,
            header,
            lines,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId,
            null
        );
    }

    public StoredInsertWithInlineExpirationOutcome insertAggregateWithCanonicalLocksAndExpiration(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        Instant referenceNow,
        Runnable postLockValidator
    ) {
        if (!hasDataSource()) {
            return new StoredInsertWithInlineExpirationOutcome(
                insertAggregateWithCanonicalLocks(
                    canonicalResourceRoots,
                    header,
                    lines,
                    capacityByResourceId,
                    hierarchyRelatedIdsByResourceId,
                    postLockValidator
                ),
                List.of()
            );
        }
        return insertAggregateInternal(
            canonicalResourceRoots,
            header,
            lines,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId,
            referenceNow,
            postLockValidator
        );
    }

    public StoredReservationAggregate insertAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        Runnable postLockValidator
    ) {
        return insertAggregateInternal(
            canonicalResourceRoots,
            header,
            lines,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId,
            null,
            postLockValidator
        ).aggregate();
    }

    private StoredInsertWithInlineExpirationOutcome insertAggregateInternal(
        List<UUID> canonicalResourceRoots,
        StoredReservation header,
        List<StoredReservationLine> lines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        Instant referenceNow,
        Runnable postLockValidator
    ) {
        if (header == null || lines == null || lines.isEmpty()) {
            throw new ReservationsRepositoryException("Reservation aggregate requires header and at least one line");
        }
        List<UUID> sortedLockKeys = canonicalLockOrder(canonicalResourceRoots);
        String advisoryLockSql = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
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
        String insertHeaderSql = "INSERT INTO reservations.reservation (" + HEADER_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";
        String insertLineSql = "INSERT INTO reservations.reservation_line (" + LINE_COLUMNS
            + ") VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)";

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psLock = conn.prepareStatement(advisoryLockSql)) {
                    for (UUID key : sortedLockKeys) {
                        psLock.setString(1, key.toString());
                        psLock.execute();
                    }
                }
                List<StoredReservation> expiredInline = referenceNow != null
                    ? expireStalePendingTouchingRoots(conn, sortedLockKeys, referenceNow)
                    : List.of();
                if (postLockValidator != null) {
                    app.resourcehub.shared.repository.base.SharedTransactionContext.executeWithBoundResource(
                        conn,
                        () -> {
                            postLockValidator.run();
                            return null;
                        }
                    );
                }
                if (hierarchyRelatedIdsByResourceId != null && !hierarchyRelatedIdsByResourceId.isEmpty()) {
                    try (PreparedStatement psHier = conn.prepareStatement(hierarchyOverlapSql)) {
                        for (int i = 0; i < lines.size(); i++) {
                            StoredReservationLine line = lines.get(i);
                            List<UUID> relatedIds = hierarchyRelatedIdsByResourceId.get(line.resourceId());
                            if (relatedIds == null || relatedIds.isEmpty()) {
                                continue;
                            }
                            for (int j = 0; j < i; j++) {
                                StoredReservationLine prior = lines.get(j);
                                if (relatedIds.contains(prior.resourceId())
                                    && prior.startAt().isBefore(line.endAt())
                                    && line.startAt().isBefore(prior.endAt())) {
                                    conn.rollback();
                                    throw new ReservationsRepositoryException(
                                        "Hierarchy conflict detected on line " + i,
                                        null,
                                        "23P01",
                                        i,
                                        false
                                    );
                                }
                            }
                            psHier.setArray(1, conn.createArrayOf("uuid", relatedIds.toArray()));
                            psHier.setTimestamp(2, Timestamp.from(line.startAt()));
                            psHier.setTimestamp(3, Timestamp.from(line.endAt()));
                            try (ResultSet rsHier = psHier.executeQuery()) {
                                if (rsHier.next()) {
                                    conn.rollback();
                                    throw new ReservationsRepositoryException(
                                        "Concurrent hierarchy conflict detected under canonical root lock on line " + i,
                                        null,
                                        "23P01",
                                        i,
                                        false
                                    );
                                }
                            }
                        }
                    }
                }
                try (PreparedStatement psOverlap = conn.prepareStatement(overlapSql)) {
                    for (int i = 0; i < lines.size(); i++) {
                        StoredReservationLine line = lines.get(i);
                        List<Instant> starts = new ArrayList<>();
                        List<Instant> ends = new ArrayList<>();
                        List<Integer> units = new ArrayList<>();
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
                        for (int j = 0; j < i; j++) {
                            StoredReservationLine prior = lines.get(j);
                            if (prior.resourceId().equals(line.resourceId())
                                && prior.startAt().isBefore(line.endAt())
                                && line.startAt().isBefore(prior.endAt())) {
                                starts.add(prior.startAt());
                                ends.add(prior.endAt());
                                units.add(prior.requestedUnits());
                            }
                        }
                        Integer capacity = capacityByResourceId == null
                            ? null
                            : capacityByResourceId.get(line.resourceId());
                        if (capacity == null || capacity <= 1) {
                            if (capacity != null && line.requestedUnits() > capacity) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Requested units exceed resource capacity under canonical lock on line " + i,
                                    null,
                                    null,
                                    i,
                                    true
                                );
                            }
                            if (!starts.isEmpty()) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Concurrent booking conflict detected under canonical lock on line " + i,
                                    null,
                                    "23P01",
                                    i,
                                    false
                                );
                            }
                        } else {
                            int peak = peakOccupancyUnits(starts, ends, units, line.startAt(), line.endAt());
                            if (peak + line.requestedUnits() > capacity) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Concurrent booking capacity exceeded under canonical lock on line " + i,
                                    null,
                                    null,
                                    i,
                                    true
                                );
                            }
                        }
                    }
                }
                try (PreparedStatement psHeader = conn.prepareStatement(insertHeaderSql)) {
                    bindHeader(psHeader, header);
                    psHeader.executeUpdate();
                }
                try (PreparedStatement psLine = conn.prepareStatement(insertLineSql)) {
                    for (StoredReservationLine line : lines) {
                        bindLine(psLine, line);
                        psLine.executeUpdate();
                    }
                }
                conn.commit();
                return new StoredInsertWithInlineExpirationOutcome(
                    new StoredReservationAggregate(header, List.copyOf(lines)),
                    expiredInline
                );
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.insertAggregateWithCanonicalLocks");
    }

    public int findMaxCommittedFutureUnits(UUID resourceId, Instant fromInclusive) {
        if (resourceId == null || fromInclusive == null) {
            throw new ReservationsRepositoryException("resourceId and fromInclusive must not be null");
        }
        String sql = """
            SELECT rl.start_at, rl.end_at, rl.requested_units
            FROM reservations.reservation_line rl
            JOIN reservations.reservation r ON r.id = rl.reservation_id
            WHERE rl.resource_id = ?
              AND rl.status = 'ACTIVE'
              AND r.status IN ('PENDING', 'CONFIRMED')
              AND rl.end_at > ?::timestamptz
            """;
        return executeWithConnection(conn -> {
            List<Instant> starts = new ArrayList<>();
            List<Instant> ends = new ArrayList<>();
            List<Integer> units = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                ps.setTimestamp(2, Timestamp.from(fromInclusive));
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        starts.add(rs.getTimestamp("start_at").toInstant());
                        ends.add(rs.getTimestamp("end_at").toInstant());
                        units.add(rs.getInt("requested_units"));
                    }
                }
            }
            return peakOccupancyUnits(starts, ends, units, fromInclusive, null);
        }, "ReservationRepository.findMaxCommittedFutureUnits");
    }

    static int peakOccupancyUnits(
        List<Instant> starts,
        List<Instant> ends,
        List<Integer> units,
        Instant windowStart,
        Instant windowEnd
    ) {
        int count = starts == null ? 0 : starts.size();
        if (count == 0) {
            return 0;
        }
        List<Instant> eventTimes = new ArrayList<>(count * 2);
        List<Integer> eventDeltas = new ArrayList<>(count * 2);
        for (int i = 0; i < count; i++) {
            Instant start = starts.get(i).isBefore(windowStart) ? windowStart : starts.get(i);
            Instant end = windowEnd != null && ends.get(i).isAfter(windowEnd) ? windowEnd : ends.get(i);
            int delta = units.get(i);
            if (start.isBefore(end)) {
                eventTimes.add(start);
                eventDeltas.add(delta);
                eventTimes.add(end);
                eventDeltas.add(-delta);
            }
        }
        if (eventTimes.isEmpty()) {
            return 0;
        }
        Integer[] order = new Integer[eventTimes.size()];
        for (int i = 0; i < order.length; i++) {
            order[i] = i;
        }
        java.util.Arrays.sort(
            order,
            Comparator.comparing((Integer idx) -> eventTimes.get(idx))
                .thenComparingInt(idx -> eventDeltas.get(idx))
        );
        int running = 0;
        int peak = 0;
        for (Integer idx : order) {
            running += eventDeltas.get(idx);
            if (running > peak) {
                peak = running;
            }
        }
        return peak;
    }

    public static List<UUID> canonicalLockOrder(List<UUID> lockKeys) {
        if (lockKeys == null || lockKeys.isEmpty()) {
            return List.of();
        }
        return lockKeys.stream()
            .filter(java.util.Objects::nonNull)
            .distinct()
            .sorted(java.util.Comparator.comparing(UUID::toString))
            .toList();
    }

    public Optional<StoredReservationAggregate> findById(UUID reservationId) {
        String headerSql = "SELECT " + HEADER_COLUMNS + " FROM reservations.reservation WHERE id = ?";
        String linesSql = "SELECT " + LINE_COLUMNS
            + " FROM reservations.reservation_line"
            + " WHERE reservation_id = ? AND status <> 'CANCELLED'"
            + " ORDER BY line_number ASC, id ASC";
        return executeWithConnection(conn -> {
            Optional<StoredReservation> headerOpt;
            try (PreparedStatement psHeader = conn.prepareStatement(headerSql)) {
                psHeader.setObject(1, reservationId);
                try (ResultSet rs = psHeader.executeQuery()) {
                    headerOpt = rs.next() ? Optional.of(mapHeader(rs)) : Optional.empty();
                }
            }
            if (headerOpt.isEmpty()) {
                return Optional.empty();
            }
            List<StoredReservationLine> lines = new ArrayList<>();
            try (PreparedStatement psLines = conn.prepareStatement(linesSql)) {
                psLines.setObject(1, reservationId);
                try (ResultSet rs = psLines.executeQuery()) {
                    while (rs.next()) {
                        lines.add(mapLine(rs));
                    }
                }
            }
            return Optional.of(new StoredReservationAggregate(headerOpt.get(), lines));
        }, "ReservationRepository.findById");
    }

    public List<StoredReservation> findByHolderId(UUID holderId, int limit, int offset) {
        return findAllByOptionalHolderId(holderId, limit, offset);
    }

    public List<StoredReservation> findAllByOptionalHolderId(UUID optionalHolderId, int limit, int offset) {
        String sql = "SELECT " + HEADER_COLUMNS + """
            FROM reservations.reservation
            WHERE (?::uuid IS NULL OR holder_id = ?)
            ORDER BY created_at DESC, id DESC
            LIMIT ? OFFSET ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, optionalHolderId);
                ps.setObject(2, optionalHolderId);
                ps.setInt(3, limit);
                ps.setInt(4, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredReservation> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapHeader(rs));
                    }
                    return results;
                }
            }
        }, "ReservationRepository.findAllByOptionalHolderId");
    }

    public List<StoredReservationAggregate> findAggregatesByHolderId(UUID holderId, int limit, int offset) {
        return findAllAggregatesByOptionalHolderId(holderId, limit, offset);
    }

    public List<StoredReservationAggregate> findAllAggregatesByOptionalHolderId(
        UUID optionalHolderId,
        int limit,
        int offset
    ) {
        List<StoredReservation> headers = findAllByOptionalHolderId(optionalHolderId, limit, offset);
        if (headers.isEmpty()) {
            return List.of();
        }
        String linesSql = "SELECT " + LINE_COLUMNS + """
            FROM reservations.reservation_line
            WHERE reservation_id = ANY(?)
              AND status <> 'CANCELLED'
            ORDER BY reservation_id ASC, line_number ASC, id ASC
            """;
        java.util.Map<UUID, List<StoredReservationLine>> linesByReservation = new java.util.LinkedHashMap<>();
        for (StoredReservation header : headers) {
            linesByReservation.put(header.id(), new ArrayList<>());
        }
        UUID[] ids = headers.stream().map(StoredReservation::id).toArray(UUID[]::new);
        executeWithConnection(conn -> {
            java.sql.Array sqlIds = conn.createArrayOf("uuid", ids);
            try (PreparedStatement ps = conn.prepareStatement(linesSql)) {
                ps.setArray(1, sqlIds);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        StoredReservationLine line = mapLine(rs);
                        List<StoredReservationLine> bucket = linesByReservation.get(line.reservationId());
                        if (bucket != null) {
                            bucket.add(line);
                        }
                    }
                }
            } finally {
                sqlIds.free();
            }
            return null;
        }, "ReservationRepository.findAllAggregatesByOptionalHolderId");

        List<StoredReservationAggregate> aggregates = new ArrayList<>(headers.size());
        for (StoredReservation header : headers) {
            aggregates.add(new StoredReservationAggregate(header, List.copyOf(linesByReservation.get(header.id()))));
        }
        return aggregates;
    }

    public long countByHolderId(UUID holderId) {
        return countAllByOptionalHolderId(holderId);
    }

    public long countAllByOptionalHolderId(UUID optionalHolderId) {
        String sql = "SELECT COUNT(*) FROM reservations.reservation WHERE (?::uuid IS NULL OR holder_id = ?)";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, optionalHolderId);
                ps.setObject(2, optionalHolderId);
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }, "ReservationRepository.countAllByOptionalHolderId");
    }

    public List<app.resourcehub.reservations.repository.structs.StoredAgendaEntry> findActiveAgendaLinesByResource(
        UUID resourceId,
        Instant fromInclusive,
        Instant toExclusive
    ) {
        String sql = """
            SELECT r.id, r.requester_id, r.holder_id, r.origin_scope, r.status, r.pending_reason, r.expires_at,
                   r.series_id, r.series_occurrence_index, r.total_amount_minor, r.currency_code, r.payment_status,
                   r.attendance_status, r.attendance_marked_by_user_id, r.attendance_marked_at,
                   r.cancellation_source, r.caused_by_block_id, r.version, r.created_at, r.updated_at,
                   l.id AS line_id, l.reservation_id AS line_reservation_id, l.line_number,
                   l.resource_id, l.resource_root_id, l.start_at, l.end_at, l.requested_units,
                   l.is_exclusive, l.status AS line_status, l.line_amount_minor,
                   l.currency_code AS line_currency_code
            FROM reservations.reservation_line l
            JOIN reservations.reservation r ON r.id = l.reservation_id
            WHERE l.resource_id = ?
              AND l.status = 'ACTIVE'
              AND r.status IN ('CONFIRMED', 'PENDING')
              AND (?::timestamptz IS NULL
                   OR tstzrange(l.start_at, l.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)'))
            ORDER BY l.start_at ASC, l.id ASC
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                setNullableTimestamp(ps, 2, fromInclusive);
                setNullableTimestamp(ps, 3, fromInclusive);
                setNullableTimestamp(ps, 4, toExclusive);
                try (ResultSet rs = ps.executeQuery()) {
                    List<app.resourcehub.reservations.repository.structs.StoredAgendaEntry> entries = new ArrayList<>();
                    while (rs.next()) {
                        entries.add(new app.resourcehub.reservations.repository.structs.StoredAgendaEntry(
                            mapHeader(rs),
                            mapAliasedAgendaLine(rs)
                        ));
                    }
                    return entries;
                }
            }
        }, "ReservationRepository.findActiveAgendaLinesByResource");
    }

    public List<StoredReservationLine> findActiveLinesOverlapping(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd
    ) {
        return queryActiveLinesOverlapping(resourceId, rangeStart, rangeEnd, null);
    }

    public List<StoredReservationLine> findActiveLinesOverlapping(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        Instant referenceNow
    ) {
        if (!hasDataSource()) {
            return findActiveLinesOverlapping(resourceId, rangeStart, rangeEnd);
        }
        return queryActiveLinesOverlapping(resourceId, rangeStart, rangeEnd, referenceNow);
    }

    private List<StoredReservationLine> queryActiveLinesOverlapping(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        Instant referenceNow
    ) {
        String sql = "SELECT " + RL_LINE_COLUMNS + """
            FROM reservations.reservation_line rl
            JOIN reservations.reservation r ON r.id = rl.reservation_id
            WHERE rl.resource_id = ?
              AND rl.status = 'ACTIVE'
              AND (?::timestamptz IS NULL OR r.status <> 'PENDING' OR r.expires_at > ?::timestamptz)
              AND tstzrange(rl.start_at, rl.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            ORDER BY rl.start_at ASC, rl.id ASC
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                setNullableTimestamp(ps, 2, referenceNow);
                setNullableTimestamp(ps, 3, referenceNow);
                ps.setTimestamp(4, Timestamp.from(rangeStart));
                ps.setTimestamp(5, Timestamp.from(rangeEnd));
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredReservationLine> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapLine(rs));
                    }
                    return results;
                }
            }
        }, "ReservationRepository.findActiveLinesOverlapping");
    }

    public List<StoredReservationLine> findActiveLinesOverlappingExcludingReservation(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId
    ) {
        return queryActiveLinesOverlappingExcludingReservation(
            resourceId, rangeStart, rangeEnd, excludedReservationId, null
        );
    }

    public List<StoredReservationLine> findActiveLinesOverlappingExcludingReservation(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId,
        Instant referenceNow
    ) {
        if (!hasDataSource()) {
            return findActiveLinesOverlappingExcludingReservation(
                resourceId, rangeStart, rangeEnd, excludedReservationId
            );
        }
        return queryActiveLinesOverlappingExcludingReservation(
            resourceId, rangeStart, rangeEnd, excludedReservationId, referenceNow
        );
    }

    private List<StoredReservationLine> queryActiveLinesOverlappingExcludingReservation(
        UUID resourceId,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId,
        Instant referenceNow
    ) {
        String sql = "SELECT " + RL_LINE_COLUMNS + """
            FROM reservations.reservation_line rl
            JOIN reservations.reservation r ON r.id = rl.reservation_id
            WHERE rl.resource_id = ?
              AND rl.status = 'ACTIVE'
              AND rl.reservation_id <> ?
              AND (?::timestamptz IS NULL OR r.status <> 'PENDING' OR r.expires_at > ?::timestamptz)
              AND tstzrange(rl.start_at, rl.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            ORDER BY rl.start_at ASC, rl.id ASC
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resourceId);
                ps.setObject(2, excludedReservationId);
                setNullableTimestamp(ps, 3, referenceNow);
                setNullableTimestamp(ps, 4, referenceNow);
                ps.setTimestamp(5, Timestamp.from(rangeStart));
                ps.setTimestamp(6, Timestamp.from(rangeEnd));
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredReservationLine> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapLine(rs));
                    }
                    return results;
                }
            }
        }, "ReservationRepository.findActiveLinesOverlappingExcludingReservation");
    }

    public List<StoredReservationLine> findActiveLinesOverlappingForResources(
        List<UUID> resourceIds,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId
    ) {
        return queryActiveLinesOverlappingForResources(
            resourceIds, rangeStart, rangeEnd, excludedReservationId, null
        );
    }

    public List<StoredReservationLine> findActiveLinesOverlappingForResources(
        List<UUID> resourceIds,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId,
        Instant referenceNow
    ) {
        if (!hasDataSource()) {
            return findActiveLinesOverlappingForResources(
                resourceIds, rangeStart, rangeEnd, excludedReservationId
            );
        }
        return queryActiveLinesOverlappingForResources(
            resourceIds, rangeStart, rangeEnd, excludedReservationId, referenceNow
        );
    }

    private List<StoredReservationLine> queryActiveLinesOverlappingForResources(
        List<UUID> resourceIds,
        Instant rangeStart,
        Instant rangeEnd,
        UUID excludedReservationId,
        Instant referenceNow
    ) {
        if (resourceIds == null || resourceIds.isEmpty()) {
            return List.of();
        }
        String sql = excludedReservationId == null
            ? "SELECT " + RL_LINE_COLUMNS + """
                FROM reservations.reservation_line rl
                JOIN reservations.reservation r ON r.id = rl.reservation_id
                WHERE rl.resource_id = ANY(?::uuid[])
                  AND rl.status = 'ACTIVE'
                  AND (?::timestamptz IS NULL OR r.status <> 'PENDING' OR r.expires_at > ?::timestamptz)
                  AND tstzrange(rl.start_at, rl.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                ORDER BY rl.start_at ASC, rl.id ASC
                """
            : "SELECT " + RL_LINE_COLUMNS + """
                FROM reservations.reservation_line rl
                JOIN reservations.reservation r ON r.id = rl.reservation_id
                WHERE rl.resource_id = ANY(?::uuid[])
                  AND rl.status = 'ACTIVE'
                  AND rl.reservation_id <> ?
                  AND (?::timestamptz IS NULL OR r.status <> 'PENDING' OR r.expires_at > ?::timestamptz)
                  AND tstzrange(rl.start_at, rl.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
                ORDER BY rl.start_at ASC, rl.id ASC
                """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int idx = 1;
                ps.setArray(idx++, conn.createArrayOf("uuid", resourceIds.toArray()));
                if (excludedReservationId != null) {
                    ps.setObject(idx++, excludedReservationId);
                }
                setNullableTimestamp(ps, idx++, referenceNow);
                setNullableTimestamp(ps, idx++, referenceNow);
                ps.setTimestamp(idx++, Timestamp.from(rangeStart));
                ps.setTimestamp(idx, Timestamp.from(rangeEnd));
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredReservationLine> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapLine(rs));
                    }
                    return List.copyOf(results);
                }
            }
        }, "ReservationRepository.findActiveLinesOverlappingForResources");
    }

    public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        StoredReservationLine replacementLine
    ) {
        if (replacementLine == null) {
            throw new ReservationsRepositoryException("reservationId and replacementLines must not be null");
        }
        return modifyAggregateWithCanonicalLocks(
            canonicalResourceRoots,
            reservationId,
            expectedVersion,
            updatedAt,
            List.of(replacementLine)
        );
    }

    public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        List<StoredReservationLine> replacementLines
    ) {
        return modifyAggregateWithCanonicalLocks(
            canonicalResourceRoots,
            reservationId,
            expectedVersion,
            updatedAt,
            replacementLines,
            Map.of(),
            Map.of()
        );
    }

    public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        List<StoredReservationLine> replacementLines,
        Map<UUID, Integer> capacityByResourceId
    ) {
        return modifyAggregateWithCanonicalLocks(
            canonicalResourceRoots,
            reservationId,
            expectedVersion,
            updatedAt,
            replacementLines,
            capacityByResourceId,
            Map.of()
        );
    }

    public StoredModifyWithInlineExpirationOutcome modifyAggregateWithCanonicalLocksAndExpiration(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        List<StoredReservationLine> replacementLines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
    ) {
        if (!hasDataSource()) {
            return modifyAggregateWithCanonicalLocks(
                canonicalResourceRoots,
                reservationId,
                expectedVersion,
                updatedAt,
                replacementLines,
                capacityByResourceId,
                hierarchyRelatedIdsByResourceId
            ).map(agg -> new StoredModifyWithInlineExpirationOutcome(agg, List.of())).orElse(null);
        }
        return modifyAggregateInternal(
            canonicalResourceRoots,
            reservationId,
            expectedVersion,
            updatedAt,
            replacementLines,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId,
            true
        ).orElse(null);
    }

    public Optional<StoredReservationAggregate> modifyAggregateWithCanonicalLocks(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        List<StoredReservationLine> replacementLines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId
    ) {
        return modifyAggregateInternal(
            canonicalResourceRoots,
            reservationId,
            expectedVersion,
            updatedAt,
            replacementLines,
            capacityByResourceId,
            hierarchyRelatedIdsByResourceId,
            false
        ).map(StoredModifyWithInlineExpirationOutcome::aggregate);
    }

    private Optional<StoredModifyWithInlineExpirationOutcome> modifyAggregateInternal(
        List<UUID> canonicalResourceRoots,
        UUID reservationId,
        int expectedVersion,
        Instant updatedAt,
        List<StoredReservationLine> replacementLines,
        Map<UUID, Integer> capacityByResourceId,
        Map<UUID, List<UUID>> hierarchyRelatedIdsByResourceId,
        boolean expireInline
    ) {
        if (reservationId == null || replacementLines == null || replacementLines.isEmpty()) {
            throw new ReservationsRepositoryException("reservationId and replacementLines must not be null or empty");
        }
        List<UUID> sortedLockKeys = canonicalLockOrder(canonicalResourceRoots);
        String advisoryLockSql = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
        String hierarchyOverlapSql = """
            SELECT 1
            FROM reservations.reservation_line
            WHERE resource_id = ANY(?::uuid[])
              AND status = 'ACTIVE'
              AND reservation_id <> ?
              AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            LIMIT 1
            """;
        String overlapSql = """
            SELECT start_at, end_at, requested_units
            FROM reservations.reservation_line
            WHERE resource_id = ?
              AND status = 'ACTIVE'
              AND reservation_id <> ?
              AND tstzrange(start_at, end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            """;
        String updateHeaderSql = """
            UPDATE reservations.reservation
            SET version = version + 1,
                updated_at = ?
            WHERE id = ? AND version = ?
            """ + "RETURNING " + HEADER_COLUMNS;
        String cancelExcessLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'CANCELLED'
            WHERE reservation_id = ? AND line_number > ? AND status <> 'CANCELLED'
            """;
        String upsertLineSql = "INSERT INTO reservations.reservation_line (" + LINE_COLUMNS + ") "
            + "VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?) "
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
            + "RETURNING " + LINE_COLUMNS;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psLock = conn.prepareStatement(advisoryLockSql)) {
                    for (UUID key : sortedLockKeys) {
                        psLock.setString(1, key.toString());
                        psLock.execute();
                    }
                }
                List<StoredReservation> expiredInline = expireInline && updatedAt != null
                    ? expireStalePendingTouchingRoots(conn, sortedLockKeys, updatedAt)
                    : List.of();
                if (hierarchyRelatedIdsByResourceId != null && !hierarchyRelatedIdsByResourceId.isEmpty()) {
                    try (PreparedStatement psHier = conn.prepareStatement(hierarchyOverlapSql)) {
                        for (int i = 0; i < replacementLines.size(); i++) {
                            StoredReservationLine line = replacementLines.get(i);
                            List<UUID> relatedIds = hierarchyRelatedIdsByResourceId.get(line.resourceId());
                            if (relatedIds == null || relatedIds.isEmpty()) {
                                continue;
                            }
                            for (int j = 0; j < i; j++) {
                                StoredReservationLine prior = replacementLines.get(j);
                                if (relatedIds.contains(prior.resourceId())
                                    && prior.startAt().isBefore(line.endAt())
                                    && line.startAt().isBefore(prior.endAt())) {
                                    conn.rollback();
                                    throw new ReservationsRepositoryException(
                                        "Hierarchy conflict detected during modification on line " + i,
                                        null,
                                        "23P01",
                                        i,
                                        false
                                    );
                                }
                            }
                            psHier.setArray(1, conn.createArrayOf("uuid", relatedIds.toArray()));
                            psHier.setObject(2, reservationId);
                            psHier.setTimestamp(3, Timestamp.from(line.startAt()));
                            psHier.setTimestamp(4, Timestamp.from(line.endAt()));
                            try (ResultSet rsHier = psHier.executeQuery()) {
                                if (rsHier.next()) {
                                    conn.rollback();
                                    throw new ReservationsRepositoryException(
                                        "Concurrent hierarchy conflict detected under canonical lock on line " + i,
                                        null,
                                        "23P01",
                                        i,
                                        false
                                    );
                                }
                            }
                        }
                    }
                }
                try (PreparedStatement psOverlap = conn.prepareStatement(overlapSql)) {
                    for (int i = 0; i < replacementLines.size(); i++) {
                        StoredReservationLine line = replacementLines.get(i);
                        List<Instant> starts = new ArrayList<>();
                        List<Instant> ends = new ArrayList<>();
                        List<Integer> units = new ArrayList<>();
                        psOverlap.setObject(1, line.resourceId());
                        psOverlap.setObject(2, reservationId);
                        psOverlap.setTimestamp(3, Timestamp.from(line.startAt()));
                        psOverlap.setTimestamp(4, Timestamp.from(line.endAt()));
                        try (ResultSet rs = psOverlap.executeQuery()) {
                            while (rs.next()) {
                                starts.add(rs.getTimestamp("start_at").toInstant());
                                ends.add(rs.getTimestamp("end_at").toInstant());
                                units.add(rs.getInt("requested_units"));
                            }
                        }
                        for (int j = 0; j < i; j++) {
                            StoredReservationLine prior = replacementLines.get(j);
                            if (prior.resourceId().equals(line.resourceId())
                                && prior.startAt().isBefore(line.endAt())
                                && line.startAt().isBefore(prior.endAt())) {
                                starts.add(prior.startAt());
                                ends.add(prior.endAt());
                                units.add(prior.requestedUnits());
                            }
                        }
                        Integer capacity = capacityByResourceId == null
                            ? null
                            : capacityByResourceId.get(line.resourceId());
                        if (capacity == null || capacity <= 1) {
                            if (capacity != null && line.requestedUnits() > capacity) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Requested units exceed capacity during modification on line " + i,
                                    null,
                                    null,
                                    i,
                                    true
                                );
                            }
                            if (!starts.isEmpty()) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Concurrent booking conflict detected under canonical lock during modification"
                                        + " on line " + i,
                                    null,
                                    "23P01",
                                    i,
                                    false
                                );
                            }
                        } else {
                            int peak = peakOccupancyUnits(starts, ends, units, line.startAt(), line.endAt());
                            if (peak + line.requestedUnits() > capacity) {
                                conn.rollback();
                                throw new ReservationsRepositoryException(
                                    "Concurrent capacity exceeded under canonical lock during modification"
                                        + " on line " + i,
                                    null,
                                    null,
                                    i,
                                    true
                                );
                            }
                        }
                    }
                }
                StoredReservation updatedHeader;
                try (PreparedStatement psHeader = conn.prepareStatement(updateHeaderSql)) {
                    psHeader.setTimestamp(1, Timestamp.from(updatedAt));
                    psHeader.setObject(2, reservationId);
                    psHeader.setInt(3, expectedVersion);
                    try (ResultSet rs = psHeader.executeQuery()) {
                        if (!rs.next()) {
                            conn.rollback();
                            return Optional.empty();
                        }
                        updatedHeader = mapHeader(rs);
                    }
                }
                try (PreparedStatement psExcess = conn.prepareStatement(cancelExcessLinesSql)) {
                    psExcess.setObject(1, reservationId);
                    psExcess.setShort(2, (short) replacementLines.size());
                    psExcess.executeUpdate();
                }
                List<StoredReservationLine> updatedLines = new ArrayList<>(replacementLines.size());
                try (PreparedStatement psLine = conn.prepareStatement(upsertLineSql)) {
                    for (StoredReservationLine line : replacementLines) {
                        bindLine(psLine, line);
                        try (ResultSet rs = psLine.executeQuery()) {
                            if (rs.next()) {
                                updatedLines.add(mapLine(rs));
                            }
                        }
                    }
                }
                conn.commit();
                return Optional.of(new StoredModifyWithInlineExpirationOutcome(
                    new StoredReservationAggregate(updatedHeader, List.copyOf(updatedLines)),
                    expiredInline
                ));
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.modifyAggregateWithCanonicalLocks");
    }

    public List<StoredCancelledTransition> cancelReservationsByPersonSessionWithCanonicalLock(
        UUID personResourceId,
        Instant sessionStartAt,
        Instant sessionEndAt,
        String cancellationSource,
        Instant updatedAt
    ) {
        if (personResourceId == null || sessionStartAt == null || sessionEndAt == null) {
            throw new ReservationsRepositoryException(
                "personResourceId, sessionStartAt and sessionEndAt must not be null"
            );
        }
        String discoverRootsSql = """
            SELECT DISTINCT rl_all.resource_root_id
            FROM reservations.reservation r
            JOIN reservations.reservation_line rl_match ON rl_match.reservation_id = r.id
            JOIN reservations.reservation_line rl_all ON rl_all.reservation_id = r.id
            WHERE r.status IN ('PENDING', 'CONFIRMED')
              AND rl_match.resource_id = ?
              AND rl_match.status = 'ACTIVE'
              AND rl_all.status = 'ACTIVE'
              AND tstzrange(rl_match.start_at, rl_match.end_at, '[)')
                  && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            """;
        String advisoryLockSql = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
        String findMatchingIdsSql = """
            SELECT DISTINCT r.id, r.created_at
            FROM reservations.reservation r
            JOIN reservations.reservation_line rl ON rl.reservation_id = r.id
            WHERE r.status IN ('PENDING', 'CONFIRMED')
              AND rl.resource_id = ?
              AND rl.status = 'ACTIVE'
              AND tstzrange(rl.start_at, rl.end_at, '[)')
                  && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            ORDER BY r.created_at ASC, r.id ASC
            """;
        String lockHeadersSql = "SELECT " + HEADER_COLUMNS + """
            FROM reservations.reservation
            WHERE id = ANY(?)
            ORDER BY created_at ASC, id ASC
            FOR UPDATE
            """;
        String findLinesSql = "SELECT " + LINE_COLUMNS + """
            FROM reservations.reservation_line
            WHERE reservation_id = ANY(?) AND status = 'ACTIVE'
            ORDER BY reservation_id ASC, line_number ASC, id ASC
            """;
        String updateHeadersSql = """
            UPDATE reservations.reservation
            SET status = 'CANCELLED',
                pending_reason = NULL,
                expires_at = NULL,
                cancellation_source = ?,
                caused_by_block_id = NULL,
                version = version + 1,
                updated_at = ?
            WHERE id = ANY(?)
            """ + "RETURNING " + HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ANY(?) AND status = 'ACTIVE'
            """ + "RETURNING " + LINE_COLUMNS;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                List<UUID> candidateRoots = new ArrayList<>();
                candidateRoots.add(personResourceId);
                try (PreparedStatement psRoots = conn.prepareStatement(discoverRootsSql)) {
                    psRoots.setObject(1, personResourceId);
                    psRoots.setTimestamp(2, Timestamp.from(sessionStartAt));
                    psRoots.setTimestamp(3, Timestamp.from(sessionEndAt));
                    try (ResultSet rs = psRoots.executeQuery()) {
                        while (rs.next()) {
                            candidateRoots.add(rs.getObject(1, UUID.class));
                        }
                    }
                }
                try (PreparedStatement psLock = conn.prepareStatement(advisoryLockSql)) {
                    for (UUID key : canonicalLockOrder(candidateRoots)) {
                        psLock.setString(1, key.toString());
                        psLock.execute();
                    }
                }

                List<UUID> matchedIds = new ArrayList<>();
                try (PreparedStatement psIds = conn.prepareStatement(findMatchingIdsSql)) {
                    psIds.setObject(1, personResourceId);
                    psIds.setTimestamp(2, Timestamp.from(sessionStartAt));
                    psIds.setTimestamp(3, Timestamp.from(sessionEndAt));
                    try (ResultSet rs = psIds.executeQuery()) {
                        while (rs.next()) {
                            matchedIds.add(rs.getObject(1, UUID.class));
                        }
                    }
                }
                if (matchedIds.isEmpty()) {
                    conn.commit();
                    return List.of();
                }

                UUID[] idArray = matchedIds.toArray(UUID[]::new);
                java.sql.Array sqlIds = conn.createArrayOf("uuid", idArray);
                try {
                    List<StoredReservation> beforeHeaders = new ArrayList<>(matchedIds.size());
                    try (PreparedStatement psHeaders = conn.prepareStatement(lockHeadersSql)) {
                        psHeaders.setArray(1, sqlIds);
                        try (ResultSet rs = psHeaders.executeQuery()) {
                            while (rs.next()) {
                                beforeHeaders.add(mapHeader(rs));
                            }
                        }
                    }

                    Map<UUID, List<StoredReservationLine>> beforeLinesByRes = new LinkedHashMap<>();
                    for (UUID id : matchedIds) {
                        beforeLinesByRes.put(id, new ArrayList<>());
                    }
                    try (PreparedStatement psLines = conn.prepareStatement(findLinesSql)) {
                        psLines.setArray(1, sqlIds);
                        try (ResultSet rs = psLines.executeQuery()) {
                            while (rs.next()) {
                                StoredReservationLine line = mapLine(rs);
                                List<StoredReservationLine> bucket = beforeLinesByRes.get(line.reservationId());
                                if (bucket != null) {
                                    bucket.add(line);
                                }
                            }
                        }
                    }

                    Map<UUID, StoredReservation> afterHeadersByRes = new LinkedHashMap<>();
                    try (PreparedStatement psUpdH = conn.prepareStatement(updateHeadersSql)) {
                        psUpdH.setString(1, cancellationSource);
                        psUpdH.setTimestamp(2, Timestamp.from(updatedAt));
                        psUpdH.setArray(3, sqlIds);
                        try (ResultSet rs = psUpdH.executeQuery()) {
                            while (rs.next()) {
                                StoredReservation h = mapHeader(rs);
                                afterHeadersByRes.put(h.id(), h);
                            }
                        }
                    }

                    Map<UUID, List<StoredReservationLine>> afterLinesByRes = new LinkedHashMap<>();
                    for (UUID id : matchedIds) {
                        afterLinesByRes.put(id, new ArrayList<>());
                    }
                    try (PreparedStatement psRelL = conn.prepareStatement(releaseLinesSql)) {
                        psRelL.setArray(1, sqlIds);
                        try (ResultSet rs = psRelL.executeQuery()) {
                            while (rs.next()) {
                                StoredReservationLine line = mapLine(rs);
                                List<StoredReservationLine> bucket = afterLinesByRes.get(line.reservationId());
                                if (bucket != null) {
                                    bucket.add(line);
                                }
                            }
                        }
                    }

                    List<StoredCancelledTransition> transitions = new ArrayList<>(beforeHeaders.size());
                    for (StoredReservation beforeHeader : beforeHeaders) {
                        UUID id = beforeHeader.id();
                        StoredReservationAggregate beforeAgg = new StoredReservationAggregate(
                            beforeHeader,
                            List.copyOf(beforeLinesByRes.get(id))
                        );
                        List<StoredReservationLine> afterLines = afterLinesByRes.get(id).stream()
                            .sorted(java.util.Comparator.comparingInt(StoredReservationLine::lineNumber))
                            .toList();
                        StoredReservationAggregate afterAgg = new StoredReservationAggregate(
                            afterHeadersByRes.get(id),
                            afterLines
                        );
                        transitions.add(new StoredCancelledTransition(beforeAgg, afterAgg));
                    }
                    conn.commit();
                    return List.copyOf(transitions);
                } finally {
                    sqlIds.free();
                }
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.cancelReservationsByPersonSessionWithCanonicalLock");
    }

    public List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine>
        findActiveConflictingLines(
            List<UUID> familyResourceIds,
            Instant rangeStart,
            Instant rangeEnd
        ) {
        if (familyResourceIds == null || familyResourceIds.isEmpty()) {
            return List.of();
        }
        return executeWithConnection(
            conn -> queryActiveConflictingLines(conn, familyResourceIds, rangeStart, rangeEnd),
            "ReservationRepository.findActiveConflictingLines"
        );
    }

    public <T> app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<T>
        executeManualBlockWithCanonicalLocks(
            UUID rootResourceId,
            List<UUID> familyResourceIds,
            Instant rangeStart,
            Instant rangeEnd,
            boolean confirmForce,
            String cancellationSource,
            Instant updatedAt,
            java.util.function.Supplier<T> blockCreator,
            java.util.function.Function<T, UUID> blockIdExtractor
        ) {
        if (rootResourceId == null || familyResourceIds == null || familyResourceIds.isEmpty()
            || rangeStart == null || rangeEnd == null || blockCreator == null || blockIdExtractor == null) {
            throw new ReservationsRepositoryException("Manual block arguments must not be null or empty");
        }
        String discoverRootsSql = """
            SELECT DISTINCT rl_all.resource_root_id
            FROM reservations.reservation r
            JOIN reservations.reservation_line rl_match ON rl_match.reservation_id = r.id
            JOIN reservations.reservation_line rl_all ON rl_all.reservation_id = r.id
            WHERE r.status IN ('PENDING', 'CONFIRMED')
              AND rl_match.resource_id = ANY(?::uuid[])
              AND rl_match.status = 'ACTIVE'
              AND rl_all.status = 'ACTIVE'
              AND tstzrange(rl_match.start_at, rl_match.end_at, '[)')
                  && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            """;
        String advisoryLockSql = "SELECT pg_advisory_xact_lock(hashtextextended(?, 0))";
        String lockHeadersSql = "SELECT " + HEADER_COLUMNS + """
            FROM reservations.reservation
            WHERE id = ANY(?)
            ORDER BY created_at ASC, id ASC
            FOR UPDATE
            """;
        String findLinesSql = "SELECT " + LINE_COLUMNS + """
            FROM reservations.reservation_line
            WHERE reservation_id = ANY(?) AND status = 'ACTIVE'
            ORDER BY reservation_id ASC, line_number ASC, id ASC
            """;
        String updateHeadersSql = """
            UPDATE reservations.reservation
            SET status = 'CANCELLED',
                pending_reason = NULL,
                expires_at = NULL,
                cancellation_source = ?,
                caused_by_block_id = ?,
                version = version + 1,
                updated_at = ?
            WHERE id = ANY(?)
            """ + "RETURNING " + HEADER_COLUMNS;
        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ANY(?) AND status = 'ACTIVE'
            """ + "RETURNING " + LINE_COLUMNS;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                List<UUID> lockedRoots = List.of();
                for (int attempt = 0; attempt < 3; attempt++) {
                    List<UUID> candidateRoots = new ArrayList<>();
                    candidateRoots.add(rootResourceId);
                    try (PreparedStatement psRoots = conn.prepareStatement(discoverRootsSql)) {
                        psRoots.setArray(1, conn.createArrayOf("uuid", familyResourceIds.toArray()));
                        psRoots.setTimestamp(2, Timestamp.from(rangeStart));
                        psRoots.setTimestamp(3, Timestamp.from(rangeEnd));
                        try (ResultSet rs = psRoots.executeQuery()) {
                            while (rs.next()) {
                                candidateRoots.add(rs.getObject(1, UUID.class));
                            }
                        }
                    }
                    List<UUID> sortedRoots = canonicalLockOrder(candidateRoots);
                    try (PreparedStatement psLock = conn.prepareStatement(advisoryLockSql)) {
                        for (UUID key : sortedRoots) {
                            psLock.setString(1, key.toString());
                            psLock.execute();
                        }
                    }
                    List<UUID> verifiedRoots = new ArrayList<>();
                    verifiedRoots.add(rootResourceId);
                    try (PreparedStatement psVerify = conn.prepareStatement(discoverRootsSql)) {
                        psVerify.setArray(1, conn.createArrayOf("uuid", familyResourceIds.toArray()));
                        psVerify.setTimestamp(2, Timestamp.from(rangeStart));
                        psVerify.setTimestamp(3, Timestamp.from(rangeEnd));
                        try (ResultSet rs = psVerify.executeQuery()) {
                            while (rs.next()) {
                                verifiedRoots.add(rs.getObject(1, UUID.class));
                            }
                        }
                    }
                    List<UUID> sortedVerified = canonicalLockOrder(verifiedRoots);
                    if (sortedRoots.containsAll(sortedVerified)) {
                        lockedRoots = sortedRoots;
                        break;
                    }
                    if (attempt < 2) {
                        conn.rollback();
                    } else {
                        List<UUID> missingRoots = sortedVerified.stream()
                            .filter(id -> !sortedRoots.contains(id))
                            .toList();
                        try (PreparedStatement psMissingLock = conn.prepareStatement(advisoryLockSql)) {
                            for (UUID key : missingRoots) {
                                psMissingLock.setString(1, key.toString());
                                psMissingLock.execute();
                            }
                        }
                        lockedRoots = sortedVerified;
                    }
                }

                List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine> conflicts =
                    queryActiveConflictingLines(conn, familyResourceIds, rangeStart, rangeEnd);
                if (!conflicts.isEmpty() && !confirmForce) {
                    conn.rollback();
                    return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                        null, true, conflicts, List.of()
                    );
                }

                T createdBlock = app.resourcehub.shared.repository.base.SharedTransactionContext
                    .executeWithBoundResource(conn, blockCreator::get);
                UUID blockId = blockIdExtractor.apply(createdBlock);

                if (conflicts.isEmpty()) {
                    conn.commit();
                    return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                        createdBlock, false, List.of(), List.of()
                    );
                }

                List<UUID> matchedIds = conflicts.stream()
                    .map(c -> c.reservation().id())
                    .distinct()
                    .toList();
                UUID[] idArray = matchedIds.toArray(UUID[]::new);
                java.sql.Array sqlIds = conn.createArrayOf("uuid", idArray);
                try {
                    List<StoredReservation> beforeHeaders = new ArrayList<>(matchedIds.size());
                    try (PreparedStatement psHeaders = conn.prepareStatement(lockHeadersSql)) {
                        psHeaders.setArray(1, sqlIds);
                        try (ResultSet rs = psHeaders.executeQuery()) {
                            while (rs.next()) {
                                beforeHeaders.add(mapHeader(rs));
                            }
                        }
                    }
                    Map<UUID, List<StoredReservationLine>> beforeLinesByRes = new LinkedHashMap<>();
                    for (UUID id : matchedIds) {
                        beforeLinesByRes.put(id, new ArrayList<>());
                    }
                    try (PreparedStatement psLines = conn.prepareStatement(findLinesSql)) {
                        psLines.setArray(1, sqlIds);
                        try (ResultSet rs = psLines.executeQuery()) {
                            while (rs.next()) {
                                StoredReservationLine line = mapLine(rs);
                                List<StoredReservationLine> bucket = beforeLinesByRes.get(line.reservationId());
                                if (bucket != null) {
                                    bucket.add(line);
                                }
                            }
                        }
                    }

                    Map<UUID, StoredReservation> afterHeadersByRes = new LinkedHashMap<>();
                    try (PreparedStatement psUpdH = conn.prepareStatement(updateHeadersSql)) {
                        psUpdH.setString(1, cancellationSource);
                        setNullableUuid(psUpdH, 2, blockId);
                        psUpdH.setTimestamp(3, Timestamp.from(updatedAt));
                        psUpdH.setArray(4, sqlIds);
                        try (ResultSet rs = psUpdH.executeQuery()) {
                            while (rs.next()) {
                                StoredReservation h = mapHeader(rs);
                                afterHeadersByRes.put(h.id(), h);
                            }
                        }
                    }

                    Map<UUID, List<StoredReservationLine>> afterLinesByRes = new LinkedHashMap<>();
                    for (UUID id : matchedIds) {
                        afterLinesByRes.put(id, new ArrayList<>());
                    }
                    try (PreparedStatement psRelL = conn.prepareStatement(releaseLinesSql)) {
                        psRelL.setArray(1, sqlIds);
                        try (ResultSet rs = psRelL.executeQuery()) {
                            while (rs.next()) {
                                StoredReservationLine line = mapLine(rs);
                                List<StoredReservationLine> bucket = afterLinesByRes.get(line.reservationId());
                                if (bucket != null) {
                                    bucket.add(line);
                                }
                            }
                        }
                    }

                    List<StoredCancelledTransition> transitions = new ArrayList<>(beforeHeaders.size());
                    for (StoredReservation beforeHeader : beforeHeaders) {
                        UUID id = beforeHeader.id();
                        StoredReservationAggregate beforeAgg = new StoredReservationAggregate(
                            beforeHeader,
                            List.copyOf(beforeLinesByRes.get(id))
                        );
                        List<StoredReservationLine> afterLines = afterLinesByRes.get(id).stream()
                            .sorted(Comparator.comparingInt(StoredReservationLine::lineNumber))
                            .toList();
                        StoredReservationAggregate afterAgg = new StoredReservationAggregate(
                            afterHeadersByRes.get(id),
                            afterLines
                        );
                        transitions.add(new StoredCancelledTransition(beforeAgg, afterAgg));
                    }
                    conn.commit();
                    return new app.resourcehub.reservations.repository.structs.StoredForcedBlockOutcome<>(
                        createdBlock, false, conflicts, transitions
                    );
                } finally {
                    sqlIds.free();
                }
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.executeManualBlockWithCanonicalLocks");
    }

    private static List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine>
        queryActiveConflictingLines(
            Connection conn,
            List<UUID> familyResourceIds,
            Instant rangeStart,
            Instant rangeEnd
        ) throws SQLException {
        String sql = """
            SELECT r.id, r.requester_id, r.holder_id, r.origin_scope, r.status, r.pending_reason, r.expires_at,
                   r.series_id, r.series_occurrence_index, r.total_amount_minor, r.currency_code, r.payment_status,
                   r.attendance_status, r.attendance_marked_by_user_id, r.attendance_marked_at,
                   r.cancellation_source, r.caused_by_block_id, r.version, r.created_at, r.updated_at,
                   rl.id AS line_id, rl.reservation_id AS line_reservation_id, rl.line_number,
                   rl.resource_id, rl.resource_root_id, rl.start_at, rl.end_at, rl.requested_units,
                   rl.is_exclusive, rl.status AS line_status, rl.line_amount_minor,
                   rl.currency_code AS line_currency_code
            FROM reservations.reservation_line rl
            JOIN reservations.reservation r ON r.id = rl.reservation_id
            WHERE rl.resource_id = ANY(?::uuid[])
              AND rl.status = 'ACTIVE'
              AND r.status IN ('PENDING', 'CONFIRMED')
              AND tstzrange(rl.start_at, rl.end_at, '[)') && tstzrange(?::timestamptz, ?::timestamptz, '[)')
            ORDER BY r.created_at ASC, r.id ASC, rl.line_number ASC, rl.id ASC
            """;
        java.sql.Array sqlFamily = conn.createArrayOf("uuid", familyResourceIds.toArray(UUID[]::new));
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setArray(1, sqlFamily);
            ps.setTimestamp(2, Timestamp.from(rangeStart));
            ps.setTimestamp(3, Timestamp.from(rangeEnd));
            try (ResultSet rs = ps.executeQuery()) {
                List<app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine> items =
                    new ArrayList<>();
                while (rs.next()) {
                    items.add(new app.resourcehub.reservations.repository.structs.StoredConflictingReservationLine(
                        mapHeader(rs),
                        mapAliasedAgendaLine(rs)
                    ));
                }
                return List.copyOf(items);
            }
        } finally {
            sqlFamily.free();
        }
    }

    public Optional<StoredReservation> updateStatus(
        UUID reservationId,
        String newStatus,
        String pendingReason,
        Instant expiresAt,
        String cancellationSource,
        UUID causedByBlockId,
        int expectedVersion,
        Instant updatedAt
    ) {
        String updateHeaderSql = """
            UPDATE reservations.reservation
            SET status = ?,
                pending_reason = ?,
                expires_at = ?,
                cancellation_source = ?,
                caused_by_block_id = ?,
                version = version + 1,
                updated_at = ?
            WHERE id = ? AND version = ?
            """ + "RETURNING " + HEADER_COLUMNS;

        String releaseLinesSql = """
            UPDATE reservations.reservation_line
            SET status = 'RELEASED'
            WHERE reservation_id = ? AND status = 'ACTIVE'
            """;

        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                Optional<StoredReservation> updatedOpt;
                try (PreparedStatement ps = conn.prepareStatement(updateHeaderSql)) {
                    ps.setString(1, newStatus);
                    setNullableString(ps, 2, pendingReason);
                    setNullableTimestamp(ps, 3, expiresAt);
                    setNullableString(ps, 4, cancellationSource);
                    setNullableUuid(ps, 5, causedByBlockId);
                    ps.setTimestamp(6, Timestamp.from(updatedAt));
                    ps.setObject(7, reservationId);
                    ps.setInt(8, expectedVersion);
                    try (ResultSet rs = ps.executeQuery()) {
                        updatedOpt = rs.next() ? Optional.of(mapHeader(rs)) : Optional.empty();
                    }
                }
                if (updatedOpt.isPresent() && isTerminalReleaseStatus(newStatus)) {
                    releaseActiveLines(conn, releaseLinesSql, reservationId);
                }
                conn.commit();
                return updatedOpt;
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ReservationRepository.updateStatus");
    }

    private static boolean isTerminalReleaseStatus(String status) {
        return "CANCELLED".equals(status) || "REJECTED".equals(status) || "EXPIRED".equals(status);
    }

    private static void releaseActiveLines(Connection conn, String sql, UUID reservationId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, reservationId);
            ps.executeUpdate();
        }
    }

    static void bindHeader(PreparedStatement ps, StoredReservation h) throws SQLException {
        ps.setObject(1, h.id());
        ps.setObject(2, h.requesterId());
        ps.setObject(3, h.holderId());
        ps.setString(4, h.originScope());
        ps.setString(5, h.status());
        setNullableString(ps, 6, h.pendingReason());
        setNullableTimestamp(ps, 7, h.expiresAt());
        setNullableUuid(ps, 8, h.seriesId());
        if (h.seriesOccurrenceIndex() != null) {
            ps.setInt(9, h.seriesOccurrenceIndex());
        } else {
            ps.setNull(9, Types.INTEGER);
        }
        ps.setLong(10, h.totalAmountMinor());
        ps.setString(11, h.currencyCode());
        ps.setString(12, h.paymentStatus());
        setNullableString(ps, 13, h.attendanceStatus());
        setNullableUuid(ps, 14, h.attendanceMarkedByUserId());
        setNullableTimestamp(ps, 15, h.attendanceMarkedAt());
        setNullableString(ps, 16, h.cancellationSource());
        setNullableUuid(ps, 17, h.causedByBlockId());
        ps.setInt(18, h.version());
        ps.setTimestamp(19, Timestamp.from(h.createdAt()));
        ps.setTimestamp(20, Timestamp.from(h.updatedAt()));
    }

    static void bindLine(PreparedStatement ps, StoredReservationLine line) throws SQLException {
        ps.setObject(1, line.id());
        ps.setObject(2, line.reservationId());
        ps.setShort(3, line.lineNumber());
        ps.setObject(4, line.resourceId());
        ps.setObject(5, line.resourceRootId());
        ps.setTimestamp(6, Timestamp.from(line.startAt()));
        ps.setTimestamp(7, Timestamp.from(line.endAt()));
        ps.setInt(8, line.requestedUnits());
        ps.setBoolean(9, line.exclusive());
        ps.setString(10, line.status());
        ps.setLong(11, line.lineAmountMinor());
        ps.setString(12, line.currencyCode());
    }

    static StoredReservation mapHeader(ResultSet rs) throws SQLException {
        Timestamp expiresTs = rs.getTimestamp("expires_at");
        Timestamp attMarkedTs = rs.getTimestamp("attendance_marked_at");
        Integer occIndex = rs.getObject("series_occurrence_index", Integer.class);
        return new StoredReservation(
            rs.getObject("id", UUID.class),
            rs.getObject("requester_id", UUID.class),
            rs.getObject("holder_id", UUID.class),
            rs.getString("origin_scope"),
            rs.getString("status"),
            rs.getString("pending_reason"),
            expiresTs != null ? expiresTs.toInstant() : null,
            rs.getObject("series_id", UUID.class),
            occIndex,
            rs.getLong("total_amount_minor"),
            rs.getString("currency_code"),
            rs.getString("payment_status"),
            rs.getString("attendance_status"),
            rs.getObject("attendance_marked_by_user_id", UUID.class),
            attMarkedTs != null ? attMarkedTs.toInstant() : null,
            rs.getString("cancellation_source"),
            rs.getObject("caused_by_block_id", UUID.class),
            rs.getInt("version"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }

    static StoredReservationLine mapLine(ResultSet rs) throws SQLException {
        return new StoredReservationLine(
            rs.getObject("id", UUID.class),
            rs.getObject("reservation_id", UUID.class),
            rs.getShort("line_number"),
            rs.getObject("resource_id", UUID.class),
            rs.getObject("resource_root_id", UUID.class),
            rs.getTimestamp("start_at").toInstant(),
            rs.getTimestamp("end_at").toInstant(),
            rs.getInt("requested_units"),
            rs.getBoolean("is_exclusive"),
            rs.getString("status"),
            rs.getLong("line_amount_minor"),
            rs.getString("currency_code")
        );
    }

    private static StoredReservationLine mapAliasedAgendaLine(ResultSet rs) throws SQLException {
        return new StoredReservationLine(
            rs.getObject("line_id", UUID.class),
            rs.getObject("line_reservation_id", UUID.class),
            rs.getShort("line_number"),
            rs.getObject("resource_id", UUID.class),
            rs.getObject("resource_root_id", UUID.class),
            rs.getTimestamp("start_at").toInstant(),
            rs.getTimestamp("end_at").toInstant(),
            rs.getInt("requested_units"),
            rs.getBoolean("is_exclusive"),
            rs.getString("line_status"),
            rs.getLong("line_amount_minor"),
            rs.getString("line_currency_code")
        );
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value != null) {
            ps.setString(index, value);
        } else {
            ps.setNull(index, Types.VARCHAR);
        }
    }

    private static void setNullableUuid(PreparedStatement ps, int index, UUID value) throws SQLException {
        if (value != null) {
            ps.setObject(index, value);
        } else {
            ps.setNull(index, Types.OTHER);
        }
    }

    static List<StoredReservation> expireStalePendingTouchingRoots(
        Connection conn,
        List<UUID> sortedLockKeys,
        Instant referenceNow
    ) throws SQLException {
        if (sortedLockKeys == null || sortedLockKeys.isEmpty() || referenceNow == null) {
            return List.of();
        }
        String sql = """
            WITH expired_headers AS (
                UPDATE reservations.reservation r
                SET status = 'EXPIRED',
                    pending_reason = NULL,
                    expires_at = NULL,
                    version = version + 1,
                    updated_at = ?
                WHERE r.status = 'PENDING'
                  AND r.expires_at <= ?
                  AND EXISTS (
                      SELECT 1
                      FROM reservations.reservation_line rl
                      WHERE rl.reservation_id = r.id
                        AND rl.status = 'ACTIVE'
                        AND rl.resource_root_id = ANY(?::uuid[])
                  )
                RETURNING """ + " " + HEADER_COLUMNS + """
            ),
            released_lines AS (
                UPDATE reservations.reservation_line rl
                SET status = 'RELEASED'
                FROM expired_headers eh
                WHERE rl.reservation_id = eh.id
                  AND rl.status = 'ACTIVE'
            )
            SELECT """ + " " + HEADER_COLUMNS + " FROM expired_headers";
        Timestamp tsNow = Timestamp.from(referenceNow);
        java.sql.Array rootsArray = conn.createArrayOf("uuid", sortedLockKeys.toArray());
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setTimestamp(1, tsNow);
            ps.setTimestamp(2, tsNow);
            ps.setArray(3, rootsArray);
            List<StoredReservation> expired = new ArrayList<>();
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    expired.add(mapHeader(rs));
                }
            }
            return List.copyOf(expired);
        } finally {
            rootsArray.free();
        }
    }

    public List<Instant> findActiveReservationStartInstantsByHolder(
        UUID holderId,
        Instant windowStart,
        Instant windowEnd,
        UUID excludeReservationId
    ) {
        String sql = """
            SELECT MIN(l.start_at) AS first_start_at
            FROM reservations.reservation r
            JOIN reservations.reservation_line l ON l.reservation_id = r.id
            WHERE r.holder_id = ?
              AND r.status IN ('CONFIRMED', 'PENDING')
              AND l.status = 'ACTIVE'
              AND (?::uuid IS NULL OR r.id <> ?)
            GROUP BY r.id
            HAVING MIN(l.start_at) >= ? AND MIN(l.start_at) <= ?
            ORDER BY first_start_at ASC
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, holderId);
                ps.setObject(2, excludeReservationId);
                ps.setObject(3, excludeReservationId);
                ps.setTimestamp(4, Timestamp.from(windowStart));
                ps.setTimestamp(5, Timestamp.from(windowEnd));
                try (ResultSet rs = ps.executeQuery()) {
                    List<Instant> starts = new ArrayList<>();
                    while (rs.next()) {
                        starts.add(rs.getTimestamp("first_start_at").toInstant());
                    }
                    return List.copyOf(starts);
                }
            }
        }, "ReservationRepository.findActiveReservationStartInstantsByHolder");
    }

    private static void setNullableTimestamp(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }
}
