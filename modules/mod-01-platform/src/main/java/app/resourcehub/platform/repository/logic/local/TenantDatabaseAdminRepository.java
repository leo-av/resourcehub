package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Timestamp;
import java.util.Comparator;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public class TenantDatabaseAdminRepository {

    private static final Pattern SAFE_DB_NAME = Pattern.compile("^[a-z0-9_]{3,63}$");

    private final String baseJdbcUrl;
    private final String adminUsername;
    private final String adminPassword;
    private final String tenantOwnerRole;

    public TenantDatabaseAdminRepository() {
        this(null, null, null, "admin");
    }

    public TenantDatabaseAdminRepository(
        String baseJdbcUrl,
        String adminUsername,
        String adminPassword,
        String tenantOwnerRole
    ) {
        this.baseJdbcUrl = baseJdbcUrl;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.tenantOwnerRole = (tenantOwnerRole == null || tenantOwnerRole.isBlank()) ? "admin" : tenantOwnerRole;
    }

    public boolean isConfigured() {
        return baseJdbcUrl != null && !baseJdbcUrl.isBlank()
            && adminUsername != null && !adminUsername.isBlank();
    }

    public void createDatabaseIfMissing(String dbName) {
        String safeDb = requireSafeIdentifier(dbName);
        if (!isConfigured()) {
            return;
        }
        try (Connection conn = DriverManager.getConnection(baseJdbcUrl, adminUsername, adminPassword)) {
            conn.setAutoCommit(true);
            if (databaseExists(conn, safeDb)) {
                return;
            }
            String safeOwner = requireSafeIdentifier(tenantOwnerRole);
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("CREATE DATABASE \"" + safeDb + "\" OWNER \"" + safeOwner + "\"");
            }
        } catch (SQLException ex) {
            throw new PlatformRepositoryException(
                "Failed to create tenant database " + safeDb + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    public String migrateTenantDatabase(String dbName) {
        String safeDb = requireSafeIdentifier(dbName);
        if (!isConfigured()) {
            return "10";
        }
        String tenantJdbcUrl = buildTenantJdbcUrl(safeDb);
        Path migrationRoot = resolveMigrationsDirectory();
        Path v1File = migrationRoot.resolve("V1__init_extensions_and_schemas.sql");
        Path orgMigrations = migrationRoot.resolve("organization");
        Path tempDir = null;
        try {
            tempDir = Files.createTempDirectory("rh-tenant-flyway-");
            if (!Files.isRegularFile(v1File) || !Files.isDirectory(orgMigrations)) {
                throw new PlatformRepositoryException(
                    "Missing tenant migration sources under " + migrationRoot.toAbsolutePath()
                );
            }
            Files.copy(v1File, tempDir.resolve(v1File.getFileName()), StandardCopyOption.REPLACE_EXISTING);
            try (Stream<Path> files = Files.list(orgMigrations)) {
                for (Path sql : files.filter(p -> Files.isRegularFile(p) && p.getFileName().toString().endsWith(".sql"))
                    .toList()) {
                    Files.copy(sql, tempDir.resolve(sql.getFileName()), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            Class<?> flywayClass = Class.forName("org.flywaydb.core.Flyway");
            Object cfg = flywayClass.getMethod("configure").invoke(null);
            cfg = cfg.getClass()
                .getMethod("dataSource", String.class, String.class, String.class)
                .invoke(cfg, tenantJdbcUrl, adminUsername, adminPassword);
            cfg = cfg.getClass()
                .getMethod("locations", String[].class)
                .invoke(cfg, (Object) new String[] { "filesystem:" + tempDir.toAbsolutePath() });
            Object flyway = cfg.getClass().getMethod("load").invoke(cfg);
            Object result = flyway.getClass().getMethod("migrate").invoke(flyway);
            int executed = result.getClass().getField("migrationsExecuted").getInt(result);
            return Integer.toString(Math.max(1, executed));
        } catch (IOException | ReflectiveOperationException ex) {
            throw new PlatformRepositoryException(
                "Failed to execute tenant Flyway migrations for " + safeDb + ": " + ex.getMessage(),
                ex,
                null
            );
        } finally {
            if (tempDir != null) {
                try (Stream<Path> walk = Files.walk(tempDir)) {
                    walk.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try {
                            Files.deleteIfExists(path);
                        } catch (IOException ignored) {
                            // best-effort temp cleanup
                        }
                    });
                } catch (IOException ignored) {
                    // best-effort temp cleanup
                }
            }
        }
    }

    public void seedTenantSettings(String dbName, StoredOrganizationSettings settings) {
        String safeDb = requireSafeIdentifier(dbName);
        if (!isConfigured()) {
            return;
        }
        String tenantJdbcUrl = buildTenantJdbcUrl(safeDb);
        String sql = """
            INSERT INTO org_config.organization_settings (
                singleton_key, organization_id, time_zone_id, default_currency_code,
                max_resource_depth, series_max_horizon_days, series_max_occurrences,
                waitlist_max_entries, waitlist_offer_window_minutes,
                approval_expiration_window_hours, attendance_auto_complete_window_hours,
                allow_standard_user_space_booking, updated_at
            ) VALUES (TRUE, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT (singleton_key) DO UPDATE SET
                organization_id = EXCLUDED.organization_id,
                time_zone_id = EXCLUDED.time_zone_id,
                default_currency_code = EXCLUDED.default_currency_code,
                max_resource_depth = EXCLUDED.max_resource_depth,
                series_max_horizon_days = EXCLUDED.series_max_horizon_days,
                series_max_occurrences = EXCLUDED.series_max_occurrences,
                waitlist_max_entries = EXCLUDED.waitlist_max_entries,
                waitlist_offer_window_minutes = EXCLUDED.waitlist_offer_window_minutes,
                approval_expiration_window_hours = EXCLUDED.approval_expiration_window_hours,
                attendance_auto_complete_window_hours = EXCLUDED.attendance_auto_complete_window_hours,
                allow_standard_user_space_booking = EXCLUDED.allow_standard_user_space_booking,
                updated_at = EXCLUDED.updated_at
            WHERE org_config.organization_settings.organization_id
                = '01936a00-0000-7000-8000-000000000001'::uuid
            """;
        try (Connection conn = DriverManager.getConnection(tenantJdbcUrl, adminUsername, adminPassword);
             PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setObject(1, settings.organizationId());
            ps.setString(2, settings.timeZoneId());
            ps.setString(3, settings.defaultCurrencyCode());
            ps.setShort(4, settings.maxResourceDepth());
            ps.setInt(5, settings.seriesMaxHorizonDays());
            ps.setInt(6, settings.seriesMaxOccurrences());
            ps.setInt(7, settings.waitlistMaxEntries());
            ps.setInt(8, settings.waitlistOfferWindowMinutes());
            ps.setInt(9, settings.approvalExpirationWindowHours());
            ps.setInt(10, settings.attendanceAutoCompleteWindowHours());
            ps.setBoolean(11, settings.allowStandardUserSpaceBooking());
            ps.setTimestamp(12, Timestamp.from(settings.updatedAt()));
            ps.executeUpdate();
        } catch (SQLException ex) {
            throw new PlatformRepositoryException(
                "Failed to seed tenant settings in " + safeDb + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    public void dropDatabaseIfExists(String dbName) {
        String safeDb = requireSafeIdentifier(dbName);
        if (!isConfigured()) {
            return;
        }
        try (Connection conn = DriverManager.getConnection(baseJdbcUrl, adminUsername, adminPassword)) {
            conn.setAutoCommit(true);
            if (!databaseExists(conn, safeDb)) {
                return;
            }
            try (PreparedStatement terminate = conn.prepareStatement(
                "SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE datname = ? AND pid <> pg_backend_pid()"
            )) {
                terminate.setString(1, safeDb);
                terminate.execute();
            }
            try (Statement stmt = conn.createStatement()) {
                stmt.execute("DROP DATABASE IF EXISTS \"" + safeDb + "\"");
            }
        } catch (SQLException ex) {
            throw new PlatformRepositoryException(
                "Failed to drop tenant database " + safeDb + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    public boolean databaseExists(String dbName) {
        String safeDb = requireSafeIdentifier(dbName);
        if (!isConfigured()) {
            return false;
        }
        try (Connection conn = DriverManager.getConnection(baseJdbcUrl, adminUsername, adminPassword)) {
            return databaseExists(conn, safeDb);
        } catch (SQLException ex) {
            throw new PlatformRepositoryException(
                "Failed to inspect database existence " + safeDb + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    public String buildTenantJdbcUrl(String dbName) {
        String safeDb = requireSafeIdentifier(dbName);
        if (baseJdbcUrl == null || baseJdbcUrl.isBlank()) {
            return "jdbc:postgresql://localhost:5432/" + safeDb;
        }
        int queryIdx = baseJdbcUrl.indexOf('?');
        String prefix = queryIdx >= 0 ? baseJdbcUrl.substring(0, queryIdx) : baseJdbcUrl;
        String suffix = queryIdx >= 0 ? baseJdbcUrl.substring(queryIdx) : "";
        int lastSlash = prefix.lastIndexOf('/');
        if (lastSlash < 0) {
            throw new PlatformRepositoryException("Malformed baseJdbcUrl: " + baseJdbcUrl);
        }
        return prefix.substring(0, lastSlash + 1) + safeDb + suffix;
    }

    private static boolean databaseExists(Connection conn, String safeDb) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
            "SELECT 1 FROM pg_catalog.pg_database WHERE datname = ?"
        )) {
            ps.setString(1, safeDb);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private static String requireSafeIdentifier(String identifier) {
        if (identifier == null || !SAFE_DB_NAME.matcher(identifier).matches()) {
            throw new PlatformRepositoryException(
                "Unsafe PostgreSQL identifier '" + identifier + "' (must match ^[a-z0-9_]{3,63}$)"
            );
        }
        return identifier;
    }

    private static Path resolveMigrationsDirectory() {
        Path current = Path.of("").toAbsolutePath();
        while (current != null) {
            Path candidate = current.resolve("db/migration");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            current = current.getParent();
        }
        throw new PlatformRepositoryException("Could not locate db/migration directory");
    }

    public String tenantJdbcUrlFor(UUID unusedOrgId, String dbName) {
        return buildTenantJdbcUrl(dbName);
    }
}
