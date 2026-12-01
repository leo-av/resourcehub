package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.base.PostgresRepository;
import app.resourcehub.platform.repository.structs.StoredPlatformAuditEntry;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

public class PlatformAuditRepository extends PostgresRepository {

    public PlatformAuditRepository() {
        super();
    }

    public PlatformAuditRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredPlatformAuditEntry insert(StoredPlatformAuditEntry entry) {
        String sql = """
            INSERT INTO platform_catalog.platform_audit_log (
                id, correlation_id, platform_admin_id, target_organization_id,
                operation_code, outcome, rejection_category, details_json, occurred_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, CAST(? AS jsonb), ?)
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, entry.id());
                ps.setString(2, entry.correlationId());
                if (entry.platformAdminId() != null) {
                    ps.setObject(3, entry.platformAdminId());
                } else {
                    ps.setNull(3, Types.OTHER);
                }
                if (entry.targetOrganizationId() != null) {
                    ps.setObject(4, entry.targetOrganizationId());
                } else {
                    ps.setNull(4, Types.OTHER);
                }
                ps.setString(5, entry.operationCode());
                ps.setString(6, entry.outcome());
                if (entry.rejectionCategory() != null) {
                    ps.setString(7, entry.rejectionCategory());
                } else {
                    ps.setNull(7, Types.VARCHAR);
                }
                ps.setString(8, entry.detailsJson() != null ? entry.detailsJson() : "{}");
                ps.setTimestamp(9, Timestamp.from(entry.occurredAt()));
                ps.executeUpdate();
                return entry;
            }
        }, "PlatformAuditRepository.insert");
    }

    public List<StoredPlatformAuditEntry> findPage(int limit, int offset) {
        String sql = """
            SELECT id, correlation_id, platform_admin_id, target_organization_id,
                   operation_code, outcome, rejection_category, details_json::text, occurred_at
            FROM platform_catalog.platform_audit_log
            ORDER BY occurred_at DESC, id DESC
            LIMIT ? OFFSET ?
            """;
        return executeWithConnection(conn -> {
            List<StoredPlatformAuditEntry> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, limit);
                ps.setInt(2, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapRow(rs));
                    }
                }
            }
            return List.copyOf(out);
        }, "PlatformAuditRepository.findPage");
    }

    public long countAll() {
        String sql = "SELECT count(*) FROM platform_catalog.platform_audit_log";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }, "PlatformAuditRepository.countAll");
    }

    private static StoredPlatformAuditEntry mapRow(ResultSet rs) throws SQLException {
        return new StoredPlatformAuditEntry(
            rs.getObject("id", UUID.class),
            rs.getString("correlation_id"),
            rs.getObject("platform_admin_id", UUID.class),
            rs.getObject("target_organization_id", UUID.class),
            rs.getString("operation_code"),
            rs.getString("outcome"),
            rs.getString("rejection_category"),
            rs.getString("details_json"),
            rs.getTimestamp("occurred_at").toInstant()
        );
    }
}
