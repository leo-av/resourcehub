package app.resourcehub.gateway.repository.logic.local;

import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

public class OrgStatusCacheRepository {

    private static final Duration DEFAULT_TTL = Duration.ofSeconds(10);

    private final Function<String, Optional<CachedOrganizationHost>> loader;
    private final Duration ttl;
    private final Clock clock;
    private final Map<String, CachedOrganizationHost> cache = new ConcurrentHashMap<>();

    public OrgStatusCacheRepository() {
        this(null, DEFAULT_TTL, Clock.systemUTC());
    }

    public OrgStatusCacheRepository(
        Function<String, Optional<CachedOrganizationHost>> loader,
        Duration ttl,
        Clock clock
    ) {
        this.loader = loader;
        this.ttl = (ttl == null || ttl.isNegative()) ? DEFAULT_TTL : ttl;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public boolean isConfigured() {
        return loader != null;
    }

    public Optional<CachedOrganizationHost> findBySlug(String orgSlug) {
        if (orgSlug == null || orgSlug.isBlank() || loader == null) {
            return Optional.empty();
        }
        String key = orgSlug.trim().toLowerCase(Locale.ROOT);
        Instant now = clock.instant();
        CachedOrganizationHost existing = cache.get(key);
        if (existing != null && !isExpired(existing, now)) {
            return Optional.of(existing);
        }
        Optional<CachedOrganizationHost> loaded = loader.apply(key);
        if (loaded == null || loaded.isEmpty()) {
            cache.remove(key);
            return Optional.empty();
        }
        CachedOrganizationHost source = loaded.get();
        CachedOrganizationHost stamped = new CachedOrganizationHost(
            source.organizationId(),
            source.slug(),
            source.status(),
            now
        );
        cache.put(key, stamped);
        return Optional.of(stamped);
    }

    public void invalidate(String orgSlug) {
        if (orgSlug != null && !orgSlug.isBlank()) {
            cache.remove(orgSlug.trim().toLowerCase(Locale.ROOT));
        }
    }

    public void invalidateAll() {
        cache.clear();
    }

    public int cachedCount() {
        return cache.size();
    }

    private boolean isExpired(CachedOrganizationHost entry, Instant now) {
        return ttl.isZero() || entry.cachedAt() == null || !entry.cachedAt().plus(ttl).isAfter(now);
    }
}
