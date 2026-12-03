package app.resourcehub.events.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredOutboxEvent(
    UUID id,
    UUID organizationId,
    String aggregateType,
    UUID aggregateId,
    String eventType,
    int schemaVersion,
    String payloadJson,
    String correlationId,
    String publishStatus,
    int retryCount,
    Instant nextAttemptAt,
    Instant occurredAt,
    Instant publishedAt
) {
}
