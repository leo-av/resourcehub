package app.resourcehub.policies.business.structs;

public record UpdatePolicyCommand(
    String name,
    PolicyParameters parameters,
    Boolean active
) {
}
