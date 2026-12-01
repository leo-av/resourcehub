package app.resourcehub.platform.business.structs;

public record PlatformLoginCommand(
    String adminAddress,
    char[] secret
) {
}
