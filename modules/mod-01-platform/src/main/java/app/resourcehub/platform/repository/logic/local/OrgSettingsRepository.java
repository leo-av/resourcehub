package app.resourcehub.platform.repository.logic.local;

import app.resourcehub.platform.repository.base.PostgresRepository;
import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredOrganizationSettings;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;

public class OrgSettingsRepository extends PostgresRepository {

    private static final String SELECT_SINGLETON = """
        SELECT singleton_key, organization_id, time_zone_id, default_currency_code,
               max_resource_depth, series_max_horizon_days, series_max_occurrences,
               waitlist_max_entries, waitlist_offer_window_minutes,
               approval_expiration_window_hours, attendance_auto_complete_window_hours,
               allow_standard_user_space_booking, updated_at
        FROM org_config.organization_settings
        WHERE singleton_key = TRUE
        """;

    public OrgSettingsRepository() {
        super();
    }

    public OrgSettingsRepository(DataSource dataSource) {
        super(dataSource);
    }

    public Optional<StoredOrganizationSettings> findSingleton() {
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(SELECT_SINGLETON);
                 ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    return Optional.of(mapRow(rs));
                }
                return Optional.empty();
            }
        }, "OrgSettingsRepository.findSingleton");
    }

    public StoredOrganizationSettings updateSingleton(StoredOrganizationSettings settings) {
        String sql = """
            UPDATE org_config.organization_settings
            SET time_zone_id = ?,
                default_currency_code = ?,
                max_resource_depth = ?,
                series_max_horizon_days = ?,
                series_max_occurrences = ?,
                waitlist_max_entries = ?,
                waitlist_offer_window_minutes = ?,
                approval_expiration_window_hours = ?,
                attendance_auto_complete_window_hours = ?,
                allow_standard_user_space_booking = ?,
                updated_at = ?
            WHERE singleton_key = TRUE AND organization_id = ?
            """;
        return executeWithConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, settings.timeZoneId());
                ps.setString(2, settings.defaultCurrencyCode());
                ps.setShort(3, settings.maxResourceDepth());
                ps.setInt(4, settings.seriesMaxHorizonDays());
                ps.setInt(5, settings.seriesMaxOccurrences());
                ps.setInt(6, settings.waitlistMaxEntries());
                ps.setInt(7, settings.waitlistOfferWindowMinutes());
                ps.setInt(8, settings.approvalExpirationWindowHours());
                ps.setInt(9, settings.attendanceAutoCompleteWindowHours());
                ps.setBoolean(10, settings.allowStandardUserSpaceBooking());
                ps.setTimestamp(11, Timestamp.from(settings.updatedAt()));
                ps.setObject(12, settings.organizationId());
                int updated = ps.executeUpdate();
                if (updated == 0) {
                    throw new PlatformRepositoryException(
                        "No singleton organization_settings found for " + settings.organizationId()
                    );
                }
                return settings;
            }
        }, "OrgSettingsRepository.updateSingleton");
    }

    private static StoredOrganizationSettings mapRow(ResultSet rs) throws SQLException {
        return new StoredOrganizationSettings(
            rs.getBoolean("singleton_key"),
            rs.getObject("organization_id", UUID.class),
            rs.getString("time_zone_id"),
            rs.getString("default_currency_code").trim(),
            rs.getShort("max_resource_depth"),
            rs.getInt("series_max_horizon_days"),
            rs.getInt("series_max_occurrences"),
            rs.getInt("waitlist_max_entries"),
            rs.getInt("waitlist_offer_window_minutes"),
            rs.getInt("approval_expiration_window_hours"),
            rs.getInt("attendance_auto_complete_window_hours"),
            rs.getBoolean("allow_standard_user_space_booking"),
            rs.getTimestamp("updated_at").toInstant()
        );
    }
}
