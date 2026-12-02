package app.resourcehub.resources.repository.logic.local;

import app.resourcehub.resources.repository.base.PostgresRepository;
import app.resourcehub.resources.repository.structs.StoredResource;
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

public class ResourceRepository extends PostgresRepository {

    private static final String BASE_SELECT = """
        SELECT id, resource_type_id, code, name, description, status, capacity,
               requires_approval, allow_professional_approval, parent_id, root_id,
               hierarchy_path::text AS hierarchy_path_text, depth, linked_user_id,
               created_at, updated_at
        FROM resources.resource
        """;

    public ResourceRepository() {
        super();
    }

    public ResourceRepository(DataSource dataSource) {
        super(dataSource);
    }

    public StoredResource insert(StoredResource resource) {
        String sql = """
            INSERT INTO resources.resource (
                id, resource_type_id, code, name, description, status, capacity,
                requires_approval, allow_professional_approval, parent_id, root_id,
                hierarchy_path, depth, linked_user_id, created_at, updated_at
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?::public.ltree, ?, ?, ?, ?)
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, resource.id());
                ps.setObject(2, resource.resourceTypeId());
                ps.setString(3, resource.code());
                ps.setString(4, resource.name());
                if (resource.description() != null) {
                    ps.setString(5, resource.description());
                } else {
                    ps.setNull(5, Types.VARCHAR);
                }
                ps.setString(6, resource.status());
                ps.setInt(7, resource.capacity());
                ps.setBoolean(8, resource.requiresApproval());
                ps.setBoolean(9, resource.allowProfessionalApproval());
                if (resource.parentId() != null) {
                    ps.setObject(10, resource.parentId());
                } else {
                    ps.setNull(10, Types.OTHER);
                }
                ps.setObject(11, resource.rootId());
                ps.setString(12, resource.hierarchyPath());
                ps.setShort(13, resource.depth());
                if (resource.linkedUserId() != null) {
                    ps.setObject(14, resource.linkedUserId());
                } else {
                    ps.setNull(14, Types.OTHER);
                }
                ps.setTimestamp(15, Timestamp.from(resource.createdAt()));
                ps.setTimestamp(16, Timestamp.from(resource.updatedAt()));
                ps.executeUpdate();
                return resource;
            }
        }, "ResourceRepository.insert");
    }

    public Optional<StoredResource> findById(UUID id) {
        String sql = BASE_SELECT + " WHERE id = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(mapRow(rs));
                    }
                    return Optional.empty();
                }
            }
        }, "ResourceRepository.findById");
    }

    public Optional<StoredResource> findByCode(String code) {
        String sql = BASE_SELECT + " WHERE code = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, code);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        return Optional.of(mapRow(rs));
                    }
                    return Optional.empty();
                }
            }
        }, "ResourceRepository.findByCode");
    }

    public List<StoredResource> findAll() {
        String sql = BASE_SELECT + " ORDER BY created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                List<StoredResource> results = new ArrayList<>();
                while (rs.next()) {
                    results.add(mapRow(rs));
                }
                return results;
            }
        }, "ResourceRepository.findAll");
    }

    public List<StoredResource> findByStatus(String status) {
        String sql = BASE_SELECT + " WHERE status = ? ORDER BY created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, status);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredResource> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                    return results;
                }
            }
        }, "ResourceRepository.findByStatus");
    }

    public List<StoredResource> findPaged(String optionalStatus, int limit, int offset) {
        String sql = optionalStatus == null
            ? BASE_SELECT + " ORDER BY created_at ASC, id ASC LIMIT ? OFFSET ?"
            : BASE_SELECT + " WHERE status = ? ORDER BY created_at ASC, id ASC LIMIT ? OFFSET ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                int idx = 1;
                if (optionalStatus != null) {
                    ps.setString(idx++, optionalStatus);
                }
                ps.setInt(idx++, limit);
                ps.setInt(idx, offset);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredResource> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                    return results;
                }
            }
        }, "ResourceRepository.findPaged");
    }

    public long countByOptionalStatus(String optionalStatus) {
        String sql = optionalStatus == null
            ? "SELECT COUNT(*) FROM resources.resource"
            : "SELECT COUNT(*) FROM resources.resource WHERE status = ?";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                if (optionalStatus != null) {
                    ps.setString(1, optionalStatus);
                }
                try (ResultSet rs = ps.executeQuery()) {
                    rs.next();
                    return rs.getLong(1);
                }
            }
        }, "ResourceRepository.countByOptionalStatus");
    }

    public StoredResource updateStatus(UUID id, String status, Instant updatedAt) {
        String sql = """
            UPDATE resources.resource
            SET status = ?, updated_at = ?
            WHERE id = ?
            RETURNING id, resource_type_id, code, name, description, status, capacity,
                      requires_approval, allow_professional_approval, parent_id, root_id,
                      hierarchy_path::text AS hierarchy_path_text, depth, linked_user_id,
                      created_at, updated_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, status);
                ps.setTimestamp(2, Timestamp.from(updatedAt));
                ps.setObject(3, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException("Resource not found: " + id);
                    }
                    return mapRow(rs);
                }
            }
        }, "ResourceRepository.updateStatus");
    }

    public StoredResource updateCapacity(UUID id, int capacity, Instant updatedAt) {
        String sql = """
            UPDATE resources.resource
            SET capacity = ?, updated_at = ?
            WHERE id = ?
            RETURNING id, resource_type_id, code, name, description, status, capacity,
                      requires_approval, allow_professional_approval, parent_id, root_id,
                      hierarchy_path::text AS hierarchy_path_text, depth, linked_user_id,
                      created_at, updated_at
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setInt(1, capacity);
                ps.setTimestamp(2, Timestamp.from(updatedAt));
                ps.setObject(3, id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        throw new SQLException("Resource not found: " + id);
                    }
                    return mapRow(rs);
                }
            }
        }, "ResourceRepository.updateCapacity");
    }

    public List<StoredResource> findByLinkedUserId(UUID linkedUserId) {
        String sql = BASE_SELECT + " WHERE linked_user_id = ? ORDER BY created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setObject(1, linkedUserId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredResource> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                    return List.copyOf(results);
                }
            }
        }, "ResourceRepository.findByLinkedUserId");
    }

    public List<StoredResource> findAncestors(String hierarchyPath, UUID excludeResourceId) {
        String sql = BASE_SELECT
            + " WHERE hierarchy_path @> ?::public.ltree AND id <> ? ORDER BY depth ASC, created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, hierarchyPath);
                ps.setObject(2, excludeResourceId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredResource> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                    return List.copyOf(results);
                }
            }
        }, "ResourceRepository.findAncestors");
    }

    public List<StoredResource> findDescendants(String hierarchyPath, UUID excludeResourceId) {
        String sql = BASE_SELECT
            + " WHERE hierarchy_path <@ ?::public.ltree AND id <> ? ORDER BY depth ASC, created_at ASC, id ASC";
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, hierarchyPath);
                ps.setObject(2, excludeResourceId);
                try (ResultSet rs = ps.executeQuery()) {
                    List<StoredResource> results = new ArrayList<>();
                    while (rs.next()) {
                        results.add(mapRow(rs));
                    }
                    return List.copyOf(results);
                }
            }
        }, "ResourceRepository.findDescendants");
    }

    public StoredResource updateHierarchySubtree(
        UUID targetId,
        UUID newParentId,
        UUID newRootId,
        String oldHierarchyPath,
        String newHierarchyPath,
        short oldDepth,
        short newDepth,
        Instant updatedAt
    ) {
        String updateDescendantsSql = """
            UPDATE resources.resource
            SET root_id = ?,
                depth = (depth - ? + ?)::smallint,
                hierarchy_path = text2ltree(?) || subpath(hierarchy_path, nlevel(text2ltree(?))),
                updated_at = ?
            WHERE id <> ?
              AND hierarchy_path <@ ?::public.ltree
            """;
        String updateTargetSql = """
            UPDATE resources.resource
            SET parent_id = ?,
                root_id = ?,
                hierarchy_path = ?::public.ltree,
                depth = ?,
                updated_at = ?
            WHERE id = ?
            RETURNING id, resource_type_id, code, name, description, status, capacity,
                      requires_approval, allow_professional_approval, parent_id, root_id,
                      hierarchy_path::text AS hierarchy_path_text, depth, linked_user_id,
                      created_at, updated_at
            """;
        return executeWithConnection(conn -> {
            boolean previousAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                try (PreparedStatement psDesc = conn.prepareStatement(updateDescendantsSql)) {
                    psDesc.setObject(1, newRootId);
                    psDesc.setShort(2, oldDepth);
                    psDesc.setShort(3, newDepth);
                    psDesc.setString(4, newHierarchyPath);
                    psDesc.setString(5, oldHierarchyPath);
                    psDesc.setTimestamp(6, Timestamp.from(updatedAt));
                    psDesc.setObject(7, targetId);
                    psDesc.setString(8, oldHierarchyPath);
                    psDesc.executeUpdate();
                }
                StoredResource updatedTarget;
                try (PreparedStatement psTarget = conn.prepareStatement(updateTargetSql)) {
                    if (newParentId != null) {
                        psTarget.setObject(1, newParentId);
                    } else {
                        psTarget.setNull(1, Types.OTHER);
                    }
                    psTarget.setObject(2, newRootId);
                    psTarget.setString(3, newHierarchyPath);
                    psTarget.setShort(4, newDepth);
                    psTarget.setTimestamp(5, Timestamp.from(updatedAt));
                    psTarget.setObject(6, targetId);
                    try (ResultSet rs = psTarget.executeQuery()) {
                        if (!rs.next()) {
                            throw new SQLException("Resource not found: " + targetId);
                        }
                        updatedTarget = mapRow(rs);
                    }
                }
                conn.commit();
                return updatedTarget;
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(previousAutoCommit);
            }
        }, "ResourceRepository.updateHierarchySubtree");
    }

    private static StoredResource mapRow(ResultSet rs) throws SQLException {
        return new StoredResource(
            rs.getObject("id", UUID.class),
            rs.getObject("resource_type_id", UUID.class),
            rs.getString("code"),
            rs.getString("name"),
            rs.getString("description"),
            rs.getString("status"),
            rs.getInt("capacity"),
            rs.getBoolean("requires_approval"),
            rs.getBoolean("allow_professional_approval"),
            rs.getObject("parent_id", UUID.class),
            rs.getObject("root_id", UUID.class),
            rs.getString("hierarchy_path_text"),
            rs.getShort("depth"),
            rs.getObject("linked_user_id", UUID.class),
            rs.getTimestamp("created_at").toInstant(),
            rs.getTimestamp("updated_at").toInstant()
        );
    }
}
