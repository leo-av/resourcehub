package app.resourcehub.resources.business.structs;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public record ResourceHierarchyFamily(
    CatalogResource target,
    List<CatalogResource> ancestors,
    List<CatalogResource> descendants
) {

    public ResourceHierarchyFamily {
        if (target == null) {
            throw new IllegalArgumentException("target must not be null");
        }
        ancestors = ancestors == null ? List.of() : List.copyOf(ancestors);
        descendants = descendants == null ? List.of() : List.copyOf(descendants);
    }

    public List<UUID> relatedIds() {
        Set<UUID> ids = new LinkedHashSet<>();
        for (CatalogResource ancestor : ancestors) {
            if (!ancestor.id().equals(target.id())) {
                ids.add(ancestor.id());
            }
        }
        for (CatalogResource descendant : descendants) {
            if (!descendant.id().equals(target.id())) {
                ids.add(descendant.id());
            }
        }
        return List.copyOf(ids);
    }

    public List<UUID> allMemberIds() {
        List<UUID> ids = new ArrayList<>(1 + ancestors.size() + descendants.size());
        ids.add(target.id());
        ids.addAll(relatedIds());
        return List.copyOf(ids);
    }
}
