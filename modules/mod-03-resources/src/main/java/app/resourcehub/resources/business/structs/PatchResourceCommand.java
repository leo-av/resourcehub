package app.resourcehub.resources.business.structs;

public record PatchResourceCommand(
    Integer capacity,
    ResourceStatus status
) {

    public PatchResourceCommand(Integer capacity) {
        this(capacity, null);
    }
}
