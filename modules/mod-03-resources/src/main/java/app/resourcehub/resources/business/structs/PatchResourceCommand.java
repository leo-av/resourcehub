package app.resourcehub.resources.business.structs;

import java.util.UUID;

public record PatchResourceCommand(
    Integer capacity,
    ResourceStatus status,
    UUID parentId,
    Boolean clearParent
) {

    public PatchResourceCommand(Integer capacity) {
        this(capacity, null, null, null);
    }

    public PatchResourceCommand(Integer capacity, ResourceStatus status) {
        this(capacity, status, null, null);
    }
}
