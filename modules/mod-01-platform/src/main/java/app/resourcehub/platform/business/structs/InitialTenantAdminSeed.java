package app.resourcehub.platform.business.structs;

public record InitialTenantAdminSeed(
    Organization organization,
    String adminAddress,
    String displayName,
    char[] secret
) {
}
