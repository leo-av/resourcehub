package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.base.PostgresRepository;
import app.resourcehub.platform.repository.structs.StoredProvisioningStep;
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

public class ProvisioningStepRepository extends PostgresRepository {

    private static final String BASE_SELECT = """
        SELECT id, organization_id, step_order, step_code, status, attempt_count,
               last_error_detail, started_at, completed_at
        FROM platform_catalog.provisioning_step
        """;

    public ProvisioningStepRepository() {
        super();
    }

    public ProvisioningStepRepository(DataSource dataSource) {
        super(dataSource);
    }

    public void insertAll(List<StoredProvisioningStep> steps) {
        String sql = """
            INSERT INTO platform_catalog.provisioning_step (
                id, organization_id, step_order, step_code, status, attempt_count,
                last_error_detail, started_at, completed_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
            """;
        executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                for (StoredProvisioningStep step : steps) {
                    ps.setObject(1, step.id());
                    ps.setObject(2, step.organizationId());
                    ps.setShort(3, step.stepOrder());
                    ps.setString(4, step.stepCode());
                    ps.setString(5, step.status());
                    ps.setInt(6, step.attemptCount());
                    if (step.lastErrorDetail() != null) {
                        ps.setString(7, step.lastErrorDetail());
                    } else {
                        ps.setNull(7, Types.VARCHAR);
                    }
                    setNullableTimestamp(ps, 8, step.startedAt());
                    setNullableTimestamp(ps, 9, step.completedAt());
                    ps.addBatch();
                }
                ps.executeBatch();
            }
            return null;
        }, "ProvisioningStepRepository.insertAll");
    }

    public List<StoredProvisioningStep> findByOrganizationId(UUID organizationId) {
        String sql = BASE_SELECT + " WHERE organization_id = ? ORDER BY step_order ASC";
        return executeWithConnection(conn -> {
            List<StoredProvisioningStep> out = new ArrayList<>();
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, organizationId);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        out.add(mapRow(rs));
                    }
                }
            }
            return List.copyOf(out);
        }, "ProvisioningStepRepository.findByOrganizationId");
    }

    public Optional<StoredProvisioningStep> findByOrgAndCode(UUID organizationId, String stepCode) {
        String sql = BASE_SELECT + " WHERE organization_id = ? AND step_code = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, organizationId);
                ps.setString(2, stepCode);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
                }
            }
        }, "ProvisioningStepRepository.findByOrgAndCode");
    }

    public void updateState(
        UUID organizationId,
        String stepCode,
        String status,
        int attemptCount,
        String lastErrorDetail,
        Instant startedAt,
        Instant completedAt
    ) {
        String sql = """
            UPDATE platform_catalog.provisioning_step
            SET status = ?, attempt_count = ?, last_error_detail = ?, started_at = ?, completed_at = ?
            WHERE organization_id = ? AND step_code = ?
            """;
        executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, status);
                ps.setInt(2, attemptCount);
                if (lastErrorDetail != null) {
                    ps.setString(3, lastErrorDetail);
                } else {
                    ps.setNull(3, Types.VARCHAR);
                }
                setNullableTimestamp(ps, 4, startedAt);
                setNullableTimestamp(ps, 5, completedAt);
                ps.setObject(6, organizationId);
                ps.setString(7, stepCode);
                ps.executeUpdate();
            }
            return null;
        }, "ProvisioningStepRepository.updateState");
    }

    private static void setNullableTimestamp(PreparedStatement ps, int index, Instant value) throws SQLException {
        if (value != null) {
            ps.setTimestamp(index, Timestamp.from(value));
        } else {
            ps.setNull(index, Types.TIMESTAMP_WITH_TIMEZONE);
        }
    }

    private static StoredProvisioningStep mapRow(ResultSet rs) throws SQLException {
        Timestamp started = rs.getTimestamp("started_at");
        Timestamp completed = rs.getTimestamp("completed_at");
        return new StoredProvisioningStep(
            rs.getObject("id", UUID.class),
            rs.getObject("organization_id", UUID.class),
            rs.getShort("step_order"),
            rs.getString("step_code"),
            rs.getString("status"),
            rs.getInt("attempt_count"),
            rs.getString("last_error_detail"),
            started != null ? started.toInstant() : null,
            completed != null ? completed.toInstant() : null
        );
    }
}
