package app.resourcehub.events.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredIdempotentOperation(
    UUID id,
    String actorId,
    String operationCode,
    String idempotencyKey,
    String payloadHash,
    String responseOutcome,
    String responseBodyJson,
    Instant createdAt,
    Instant expiresAt
) {
}
