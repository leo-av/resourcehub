package app.resourcehub.platform.business.structs;

import java.util.List;

public record TenantExpirationJobReport(
    int activeOrganizationsScanned,
    int organizationsSucceeded,
    int organizationsFailed,
    int totalExpiredReservations,
    List<String> failureDetails
) {

    public TenantExpirationJobReport {
        failureDetails = failureDetails == null ? List.of() : List.copyOf(failureDetails);
    }
}
