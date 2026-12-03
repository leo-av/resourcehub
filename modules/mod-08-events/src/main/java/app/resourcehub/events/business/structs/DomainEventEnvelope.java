package app.resourcehub.events.business.structs;

import java.time.Instant;
import java.util.UUID;

public record DomainEventEnvelope(
    UUID id,
    UUID organizationId,
    String aggregateType,
    UUID aggregateId,
    String eventType,
    int schemaVersion,
    String payloadJson,
    String correlationId,
    OutboxPublishStatus publishStatus,
    int retryCount,
    Instant occurredAt
) {
}
