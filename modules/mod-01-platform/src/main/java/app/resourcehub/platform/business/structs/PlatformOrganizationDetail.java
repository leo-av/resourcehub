package app.resourcehub.platform.business.structs;

import java.util.List;

public record PlatformOrganizationDetail(
    Organization organization,
    List<ProvisioningStepView> steps
) {

    public PlatformOrganizationDetail {
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
