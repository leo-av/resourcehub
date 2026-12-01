package app.resourcehub.platform.business.structs;

import java.util.List;

public record PlatformAuditPage(
    List<PlatformAuditEntry> items,
    int page,
    int size,
    long totalItems,
    int totalPages
) {

    public PlatformAuditPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
