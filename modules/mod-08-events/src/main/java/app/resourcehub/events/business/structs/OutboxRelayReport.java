package app.resourcehub.events.business.structs;

public record OutboxRelayReport(
    int claimedCount,
    int publishedCount,
    int retriedCount,
    int deadLetteredCount
) {
}
