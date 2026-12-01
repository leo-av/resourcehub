package app.resourcehub.platform.business.structs;

public record CreateOrganizationCommand(
    String slug,
    String name,
    String initialTimeZoneId,
    String initialAdminAddress,
    String initialAdminDisplayName,
    char[] initialAdminSecret,
    String dbHost,
    Integer dbPort
) {

    public CreateOrganizationCommand(
        String slug,
        String name,
        String initialTimeZoneId,
        String initialAdminAddress,
        String initialAdminDisplayName,
        char[] initialAdminSecret
    ) {
        this(
            slug,
            name,
            initialTimeZoneId,
            initialAdminAddress,
            initialAdminDisplayName,
            initialAdminSecret,
            null,
            null
        );
    }
}
