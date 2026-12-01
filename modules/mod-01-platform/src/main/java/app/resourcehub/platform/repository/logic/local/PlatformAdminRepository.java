package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.base.PostgresRepository;
import app.resourcehub.platform.repository.structs.StoredPlatformAdmin;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class PlatformAdminRepository extends PostgresRepository {

    public PlatformAdminRepository() {
        super();
    }

    public PlatformAdminRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredPlatformAdmin insert(StoredPlatformAdmin admin) {
        String sql = """
            INSERT INTO platform_catalog.platform_admin (
                id, email, full_name, password_hash, status, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?)
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, admin.id());
                ps.setString(2, admin.adminAddress());
                ps.setString(3, admin.displayName());
                ps.setString(4, admin.credentialDigest());
                ps.setString(5, admin.status());
                ps.setTimestamp(6, Timestamp.from(admin.createdAt()));
                ps.setTimestamp(7, Timestamp.from(admin.updatedAt()));
                ps.executeUpdate();
                return admin;
            }
        }, "PlatformAdminRepository.insert");
    }

    public Optional<StoredPlatformAdmin> findByAddress(String adminAddress) {
        String sql = """
            SELECT id, email, full_name, password_hash, status, created_at, updated_at
            FROM platform_catalog.platform_admin
            WHERE lower(email) = lower(?)
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, adminAddress);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
                }
            }
        }, "PlatformAdminRepository.findByAddress");
    }

    public Optional<StoredPlatformAdmin> findById(UUID id) {
        String sql = """
            SELECT id, email, full_name, password_hash, status, created_at, updated_at
            FROM platform_catalog.platform_admin
            WHERE id = ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? Optional.of(mapRow(rs)) : Optional.empty();
                }
            }
        }, "PlatformAdminRepository.findById");
    }

    private static StoredPlatformAdmin mapRow(ResultSet rs) throws SQLException {
        return new StoredPlatformAdmin(
            rs.getObject("id", UUID.class),
            rs.getString("email"),
            rs.getString("full_name"),
            rs.getString("password_hash"),
            rs.getString("status"),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }
}
