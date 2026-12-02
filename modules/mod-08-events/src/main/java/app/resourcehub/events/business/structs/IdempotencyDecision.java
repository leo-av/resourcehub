package app.resourcehub.events.business.structs;

public record IdempotencyDecision(
    IdempotencyStatus status,
    boolean replayed,
    String responseOutcome,
    String responseBodyJson,
    String payloadHash
) {
}
