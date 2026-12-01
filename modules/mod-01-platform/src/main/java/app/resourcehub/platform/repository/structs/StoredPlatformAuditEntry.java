package app.resourcehub.platform.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredPlatformAuditEntry(
    UUID id,
    String correlationId,
    UUID platformAdminId,
    UUID targetOrganizationId,
    String operationCode,
    String outcome,
    String rejectionCategory,
    String detailsJson,
    Instant occurredAt
) {
}
