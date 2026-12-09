package app.resourcehub.policies.business.structs;

import java.util.UUID;

@FunctionalInterface
public interface ResourceTypeLookup {

    UUID findResourceTypeId(UUID resourceId);
}
