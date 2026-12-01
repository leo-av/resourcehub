package app.resourcehub.platform.business.structs;

public record UpdateOrganizationSettingsCommand(
    String timeZoneId,
    String defaultCurrencyCode,
    short maxResourceDepth,
    int seriesMaxHorizonDays,
    int seriesMaxOccurrences,
    int waitlistMaxEntries,
    int waitlistOfferWindowMinutes,
    int approvalExpirationWindowHours,
    int attendanceAutoCompleteWindowHours,
    boolean allowStandardUserSpaceBooking
) {
}
