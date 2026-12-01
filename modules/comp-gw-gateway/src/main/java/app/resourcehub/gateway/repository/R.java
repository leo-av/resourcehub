package app.resourcehub.gateway.repository;

import app.resourcehub.gateway.repository.logic.local.ErrorCatalogCacheRepository;
import app.resourcehub.gateway.repository.logic.local.OrgStatusCacheRepository;
import app.resourcehub.gateway.repository.structs.CachedErrorDefinition;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.Supplier;

public final class R {

    private static ErrorCatalogCacheRepository errorCatalogCacheRepository;
    private static OrgStatusCacheRepository orgStatusCacheRepository;

    private R() {
        throw new UnsupportedOperationException("Static XF repository injector");
    }

    public static void init() {
        errorCatalogCacheRepository = new ErrorCatalogCacheRepository();
        orgStatusCacheRepository = new OrgStatusCacheRepository();
    }

    public static void init(Supplier<List<CachedErrorDefinition>> catalogSupplier) {
        init(catalogSupplier, null, null, null);
    }

    public static void init(
        Supplier<List<CachedErrorDefinition>> catalogSupplier,
        Function<String, Optional<CachedOrganizationHost>> orgLookup,
        Duration orgCacheTtl,
        Clock clock
    ) {
        errorCatalogCacheRepository = new ErrorCatalogCacheRepository(catalogSupplier);
        errorCatalogCacheRepository.refresh();
        orgStatusCacheRepository = new OrgStatusCacheRepository(orgLookup, orgCacheTtl, clock);
    }

    public static ErrorCatalogCacheRepository errorCatalogCache() {
        if (errorCatalogCacheRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return errorCatalogCacheRepository;
    }

    public static OrgStatusCacheRepository orgStatusCache() {
        if (orgStatusCacheRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return orgStatusCacheRepository;
    }

    public static void terminate() {
        errorCatalogCacheRepository = null;
        orgStatusCacheRepository = null;
    }
}
