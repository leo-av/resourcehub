package app.resourcehub.events.business.structs;

import java.util.UUID;

public record PublishDomainEventCommand(
    UUID organizationId,
    String aggregateType,
    UUID aggregateId,
    String eventType,
    int schemaVersion,
    String payloadJson,
    String correlationId
) {
}
