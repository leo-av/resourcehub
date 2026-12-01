package app.resourcehub.platform.business.structs;

import java.time.Instant;
import java.util.UUID;

public record ProvisioningStepView(
    UUID id,
    UUID organizationId,
    short stepOrder,
    ProvisioningStepCode stepCode,
    ProvisioningStepStatus status,
    int attemptCount,
    String lastErrorDetail,
    Instant startedAt,
    Instant completedAt
) {
}
