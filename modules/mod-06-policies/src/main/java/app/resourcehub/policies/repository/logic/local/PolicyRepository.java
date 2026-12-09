package app.resourcehub.policies.repository.logic.local;

import app.resourcehub.policies.repository.base.PostgresRepository;
import app.resourcehub.policies.repository.structs.PoliciesRepositoryException;
import app.resourcehub.policies.repository.structs.StoredPenaltyRecord;
import app.resourcehub.policies.repository.structs.StoredPolicyRule;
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

public class PolicyRepository extends PostgresRepository {

    private static final String POLICY_COLUMNS = """
        id, code, name, policy_type, target_scope, target_id, applies_to_role,
        parameters_json::text AS parameters_json, version, is_active, created_by_user_id,
        created_at, updated_at
        """;

    private static final String PENALTY_COLUMNS = """
        id, holder_id, reservation_id, policy_id, penalty_effect, status,
        effective_from, effective_until, penalty_amount_minor, currency_code,
        revoked_by_user_id, revocation_reason, revoked_at, created_at
        """;

    public PolicyRepository() {
        super();
    }

    public PolicyRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredPolicyRule insertPolicy(StoredPolicyRule rule) {
        if (rule == null) {
            throw new PoliciesRepositoryException("policy rule must not be null");
        }
        String sql = """
            INSERT INTO policies.policy_rule (
                id, code, name, policy_type, target_scope, target_id, applies_to_role,
                parameters_json, version, is_active, created_by_user_id, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, ?, ?, ?, ?, ?)
            """;
        executeTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, rule.id());
                ps.setString(2, rule.code());
                ps.setString(3, rule.name());
                ps.setString(4, rule.policyType());
                ps.setString(5, rule.targetScope());
                setNullableUuid(ps, 6, rule.targetId());
                setNullableString(ps, 7, rule.appliesToRole());
                ps.setString(8, rule.parametersJson());
                ps.setInt(9, rule.version());
                ps.setBoolean(10, rule.active());
                ps.setObject(11, rule.createdByUserId());
                ps.setTimestamp(12, Timestamp.from(rule.createdAt()));
                ps.setTimestamp(13, Timestamp.from(rule.updatedAt()));
                ps.executeUpdate();
            }
            return null;
        }, "insertPolicy");
        return findPolicyById(rule.id()).orElse(rule);
    }

    public Optional<StoredPolicyRule> updatePolicy(
        UUID policyId,
        String name,
        String parametersJson,
        boolean active,
        int expectedVersion,
        Instant updatedAt
    ) {
        String sql = """
            UPDATE policies.policy_rule
               SET name = ?,
                   parameters_json = ?::jsonb,
                   is_active = ?,
                   version = version + 1,
                   updated_at = ?
             WHERE id = ? AND version = ?
            """;
        int updatedRows = executeTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, name);
                ps.setString(2, parametersJson);
                ps.setBoolean(3, active);
                ps.setTimestamp(4, Timestamp.from(updatedAt));
                ps.setObject(5, policyId);
                ps.setInt(6, expectedVersion);
                return ps.executeUpdate();
            }
        }, "updatePolicy");
        if (updatedRows == 0) {
            return Optional.empty();
        }
        return findPolicyById(policyId);
    }

    public Optional<StoredPolicyRule> findPolicyById(UUID policyId) {
        String sql = "SELECT " + POLICY_COLUMNS + " FROM policies.policy_rule WHERE id = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, policyId);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapPolicyRow(rs)) : Optional.empty();
                }
            }
        }, "findPolicyById");
    }

    public Optional<StoredPolicyRule> findPolicyByCode(String code) {
        String sql = "SELECT " + POLICY_COLUMNS + " FROM policies.policy_rule WHERE code = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, code);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapPolicyRow(rs)) : Optional.empty();
                }
            }
        }, "findPolicyByCode");
    }

    public long countAllPolicies() {
        String sql = "SELECT COUNT(*) FROM policies.policy_rule";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }, "countAllPolicies");
    }

    public List<StoredPolicyRule> findAllPolicies(int limit, int offset) {
        String sql = "SELECT " + POLICY_COLUMNS
            + " FROM policies.policy_rule ORDER BY created_at ASC, id ASC LIMIT ? OFFSET ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, limit);
                ps.setInt(2, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    return mapPolicyRows(rs);
                }
            }
        }, "findAllPolicies");
    }

    public List<StoredPolicyRule> findActivePolicies() {
        String sql = "SELECT " + POLICY_COLUMNS
            + " FROM policies.policy_rule WHERE is_active = TRUE ORDER BY created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                return mapPolicyRows(rs);
            }
        }, "findActivePolicies");
    }

    public StoredPenaltyRecord insertPenaltyRecord(StoredPenaltyRecord record) {
        if (record == null) {
            throw new PoliciesRepositoryException("penalty record must not be null");
        }
        String sql = """
            INSERT INTO policies.penalty_record (
                id, holder_id, reservation_id, policy_id, penalty_effect, status,
                effective_from, effective_until, penalty_amount_minor, currency_code,
                revoked_by_user_id, revocation_reason, revoked_at, created_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        executeTransaction(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, record.id());
                ps.setObject(2, record.holderId());
                ps.setObject(3, record.reservationId());
                ps.setObject(4, record.policyId());
                ps.setString(5, record.penaltyEffect());
                ps.setString(6, record.status());
                ps.setTimestamp(7, Timestamp.from(record.effectiveFrom()));
                setNullableTimestamp(ps, 8, record.effectiveUntil());
                if (record.penaltyAmountMinor() == null) {
                    ps.setNull(9, Types.BIGINT);
                } else {
                    ps.setLong(9, record.penaltyAmountMinor());
                }
                setNullableString(ps, 10, record.currencyCode());
                setNullableUuid(ps, 11, record.revokedByUserId());
                setNullableString(ps, 12, record.revocationReason());
                setNullableTimestamp(ps, 13, record.revokedAt());
                ps.setTimestamp(14, Timestamp.from(record.createdAt()));
                ps.executeUpdate();
            }
            return null;
        }, "insertPenaltyRecord");
        return record;
    }

    public List<StoredPenaltyRecord> findActivePenaltiesForHolder(UUID holderId, Instant now) {
        String sql = "SELECT " + PENALTY_COLUMNS + """
             FROM policies.penalty_record
            WHERE holder_id = ?
              AND status = 'ACTIVE'
              AND effective_from <= ?
              AND (effective_until IS NULL OR effective_until > ?)
            ORDER BY effective_from ASC, id ASC
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, holderId);
                Timestamp ts = Timestamp.from(now);
                ps.setTimestamp(2, ts);
                ps.setTimestamp(3, ts);
                try (ResultSet rs = ps.executeQuery()) {
                    return mapPenaltyRows(rs);
                }
            }
        }, "findActivePenaltiesForHolder");
    }

    private static List<StoredPolicyRule> mapPolicyRows(ResultSet rs) throws SQLException {
        List<StoredPolicyRule> result = new ArrayList<>();
        while (rs.next()) {
            result.add(mapPolicyRow(rs));
        }
        return result;
    }

    private static StoredPolicyRule mapPolicyRow(ResultSet rs) throws SQLException {
        return new StoredPolicyRule(
            rs.getObject("id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("policy_type"),
            rs.getString("target_scope"),
            rs.getObject("target_id", UUID.class),
            rs.getString("applies_to_role"),
            rs.getString("parameters_json"),
            rs.getInt("version"),
            rs.getBoolean("is_active"),
            rs.getObject("created_by_user_id", UUID.class),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }

    private static List<StoredPenaltyRecord> mapPenaltyRows(ResultSet rs) throws SQLException {
        List<StoredPenaltyRecord> result = new ArrayList<>();
        while (rs.next()) {
            result.add(mapPenaltyRow(rs));
        }
        return result;
    }

    private static StoredPenaltyRecord mapPenaltyRow(ResultSet rs) throws SQLException {
        Timestamp effectiveUntil = rs.getTimestamp("effective_until");
        long amountRaw = rs.getLong("penalty_amount_minor");
        Long amountMinor = rs.wasNull() ? null : amountRaw;
        Timestamp revokedAt = rs.getTimestamp("revoked_at");
        String currencyRaw = rs.getString("currency_code");
        return new StoredPenaltyRecord(
            rs.getObject("id", UUID.class),
            rs.getObject("holder_id", UUID.class),
            rs.getObject("reservation_id", UUID.class),
            rs.getObject("policy_id", UUID.class),
            rs.getString("penalty_effect"),
            rs.getString("status"),
            rs.getTimestamp("effective_from").toInstant(),
            effectiveUntil != null ? effectiveUntil.toInstant() : null,
            amountMinor,
            currencyRaw != null ? currencyRaw.trim() : null,
            rs.getObject("revoked_by_user_id", UUID.class),
            rs.getString("revocation_reason"),
            revokedAt != null ? revokedAt.toInstant() : null,
            rs.getTimestamp("created_at").toInstant()
        );
    }

    private static void setNullableUuid(PreparedStatement ps, int index, UUID value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.OTHER);
        } else {
            ps.setObject(index, value);
        }
    }

    private static void setNullableString(PreparedStatement ps, int index, String value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.VARCHAR);
        } else {
            ps.setString(index, value);
        }
    }

    private static void setNullableTimestamp(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value == null) {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        } else {
            ps.setTimestamp(index, Timestamp.from(value));
        }
    }
}
