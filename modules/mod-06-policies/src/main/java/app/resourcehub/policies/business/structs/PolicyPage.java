package app.resourcehub.policies.business.structs;

import java.util.List;

public record PolicyPage(
    List<PolicyRule> items,
    int page,
    int size,
    long totalItems,
    int totalPages
) {

    public PolicyPage {
        items = items == null ? List.of() : List.copyOf(items);
    }
}
