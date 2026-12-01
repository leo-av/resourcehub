package app.resourcehub.platform.business.structs;

import java.util.List;

public record TenantMigrationReport(
    int totalActive,
    int migratedCount,
    int failedCount,
    List<String> failures
) {

    public TenantMigrationReport {
        failures = failures == null ? List.of() : List.copyOf(failures);
    }
}
