package app.resourcehub.policies.business.structs;

import app.resourcehub.shared.business.structs.TimeInterval;
import java.util.UUID;

public record PolicyEvaluationTargetLine(
    UUID resourceId,
    UUID resourceTypeId,
    TimeInterval interval,
    int requestedUnits
) {
}
