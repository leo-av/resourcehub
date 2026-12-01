package app.resourcehub.platform.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredProvisioningStep(
    UUID id,
    UUID organizationId,
    short stepOrder,
    String stepCode,
    String status,
    int attemptCount,
    String lastErrorDetail,
    Instant startedAt,
    Instant completedAt
) {
}
