package app.resourcehub.platform.repository.base;

import app.resourcehub.platform.repository.structs.PlatformRepositoryException;
import app.resourcehub.platform.repository.structs.StoredTenantPoolStats;
import app.resourcehub.platform.repository.structs.TenantRouterPolicy;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import javax.sql.DataSource;

public class TenantConnectionRouter implements AutoCloseable {

    private static final Pattern SAFE_DB_NAME = Pattern.compile("^[a-z0-9_]{3,63}$");

    public interface PoolFactory {
        ManagedPool create(UUID orgId, String jdbcUrl, String username, String password, int maxPoolSize);
    }

    public interface ManagedPool extends AutoCloseable {
        DataSource dataSource();

        int maxPoolSize();

        int minimumIdle();

        boolean isClosed();

        @Override
        void close();
    }

    private final TenantRouterPolicy policy;
    private final String baseJdbcUrl;
    private final String username;
    private final String password;
    private final Clock clock;
    private final PoolFactory poolFactory;
    private final Map<UUID, PoolEntry> pools;
    private int reservedConnections;

    public TenantConnectionRouter(
        TenantRouterPolicy policy,
        String baseJdbcUrl,
        String username,
        String password,
        Clock clock
    ) {
        this(policy, baseJdbcUrl, username, password, clock, null);
    }

    public TenantConnectionRouter(
        TenantRouterPolicy policy,
        String baseJdbcUrl,
        String username,
        String password,
        Clock clock,
        PoolFactory customFactory
    ) {
        if (policy == null) {
            throw new PlatformRepositoryException("TenantRouterPolicy must not be null");
        }
        this.policy = policy;
        this.baseJdbcUrl = baseJdbcUrl;
        this.username = username;
        this.password = password;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.poolFactory = customFactory != null ? customFactory : this::createHikariPool;
        this.pools = new LinkedHashMap<>(16, 0.75f, true);
        this.reservedConnections = 0;
    }

    public synchronized DataSource resolveOrCreateDataSource(
        UUID organizationId,
        String dbHost,
        int dbPort,
        String dbName
    ) {
        if (organizationId == null) {
            throw new PlatformRepositoryException("organizationId must not be null");
        }
        if (dbPort < 1 || dbPort > 65535) {
            throw new PlatformRepositoryException("Invalid tenant dbPort: " + dbPort);
        }
        String safeDb = requireSafeDbName(dbName);
        Instant now = clock.instant();
        evictExpiredLocked(now);

        PoolEntry existing = pools.get(organizationId);
        if (existing != null && !existing.pool.isClosed()) {
            existing.lastAccessedAt = now;
            return existing.pool.dataSource();
        }
        if (existing != null) {
            pools.remove(organizationId);
            reservedConnections = Math.max(0, reservedConnections - existing.pool.maxPoolSize());
        }

        int needed = policy.maxConnectionsPerTenant();
        while (pools.size() >= policy.maxActivePools()
            || reservedConnections + needed > policy.maxTotalConnections()) {
            if (pools.isEmpty()) {
                throw new PlatformRepositoryException(
                    "Tenant connection budget (" + policy.maxTotalConnections() + ") cannot accommodate pool size " + needed
                );
            }
            Iterator<Map.Entry<UUID, PoolEntry>> it = pools.entrySet().iterator();
            Map.Entry<UUID, PoolEntry> lru = it.next();
            it.remove();
            closeEntryLocked(lru.getValue());
        }

        String jdbcUrl = buildTenantJdbcUrl(dbHost, dbPort, safeDb);
        ManagedPool pool = poolFactory.create(organizationId, jdbcUrl, username, password, needed);
        PoolEntry created = new PoolEntry(organizationId, safeDb, pool, now, now);
        pools.put(organizationId, created);
        reservedConnections += pool.maxPoolSize();
        return pool.dataSource();
    }

    public synchronized boolean evict(UUID organizationId) {
        if (organizationId == null) {
            return false;
        }
        PoolEntry removed = pools.remove(organizationId);
        if (removed == null) {
            return false;
        }
        closeEntryLocked(removed);
        return true;
    }

    public synchronized int evictIdleEntries() {
        return evictExpiredLocked(clock.instant());
    }

    public synchronized int totalReservedConnections() {
        return reservedConnections;
    }

    public synchronized int activePoolCount() {
        return pools.size();
    }

    public synchronized List<StoredTenantPoolStats> snapshotStats() {
        List<StoredTenantPoolStats> stats = new ArrayList<>(pools.size());
        for (PoolEntry entry : pools.values()) {
            stats.add(new StoredTenantPoolStats(
                entry.organizationId,
                entry.dbName,
                entry.pool.maxPoolSize(),
                entry.createdAt,
                entry.lastAccessedAt,
                entry.pool.isClosed()
            ));
        }
        return List.copyOf(stats);
    }

    @Override
    public synchronized void close() {
        for (PoolEntry entry : pools.values()) {
            try {
                entry.pool.close();
            } catch (RuntimeException ignored) {
                // best-effort shutdown
            }
        }
        pools.clear();
        reservedConnections = 0;
    }

    private int evictExpiredLocked(Instant now) {
        if (policy.idleTtl().isZero()) {
            return 0;
        }
        int evicted = 0;
        Iterator<Map.Entry<UUID, PoolEntry>> it = pools.entrySet().iterator();
        while (it.hasNext()) {
            PoolEntry entry = it.next().getValue();
            if (!entry.lastAccessedAt.plus(policy.idleTtl()).isAfter(now)) {
                it.remove();
                closeEntryLocked(entry);
                evicted++;
            }
        }
        return evicted;
    }

    private void closeEntryLocked(PoolEntry entry) {
        reservedConnections = Math.max(0, reservedConnections - entry.pool.maxPoolSize());
        try {
            entry.pool.close();
        } catch (RuntimeException ignored) {
            // best-effort pool closure
        }
    }

    private ManagedPool createHikariPool(
        UUID orgId,
        String jdbcUrl,
        String user,
        String pass,
        int maxPoolSize
    ) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        if (user != null) {
            config.setUsername(user);
        }
        if (pass != null) {
            config.setPassword(pass);
        }
        config.setPoolName("rh-tenant-" + orgId.toString().substring(0, 8));
        config.setMinimumIdle(0);
        config.setMaximumPoolSize(maxPoolSize);
        config.setIdleTimeout(Math.max(1000L, policy.idleTtl().toMillis()));
        config.setConnectionTimeout(policy.connectionTimeout().toMillis());
        config.setInitializationFailTimeout(-1L);
        return new HikariManagedPool(new HikariDataSource(config), maxPoolSize);
    }

    private String buildTenantJdbcUrl(String dbHost, int dbPort, String safeDb) {
        String normalizedHost = (dbHost == null || dbHost.isBlank()) ? "localhost" : dbHost.trim();
        if (baseJdbcUrl != null && !baseJdbcUrl.isBlank()) {
            int queryIdx = baseJdbcUrl.indexOf('?');
            String prefix = queryIdx >= 0 ? baseJdbcUrl.substring(0, queryIdx) : baseJdbcUrl;
            String suffix = queryIdx >= 0 ? baseJdbcUrl.substring(queryIdx) : "";
            if ("localhost".equals(normalizedHost) && dbPort == 5432) {
                int lastSlash = prefix.lastIndexOf('/');
                if (lastSlash >= 0) {
                    return prefix.substring(0, lastSlash + 1) + safeDb + suffix;
                }
            }
            return "jdbc:postgresql://" + normalizedHost + ":" + dbPort + "/" + safeDb + suffix;
        }
        return "jdbc:postgresql://" + normalizedHost + ":" + dbPort + "/" + safeDb;
    }

    private static String requireSafeDbName(String dbName) {
        if (dbName == null || !SAFE_DB_NAME.matcher(dbName).matches()) {
            throw new PlatformRepositoryException("Invalid tenant dbName: " + dbName);
        }
        return dbName;
    }

    private static final class PoolEntry {
        private final UUID organizationId;
        private final String dbName;
        private final ManagedPool pool;
        private final Instant createdAt;
        private Instant lastAccessedAt;

        private PoolEntry(
            UUID organizationId,
            String dbName,
            ManagedPool pool,
            Instant createdAt,
            Instant lastAccessedAt
        ) {
            this.organizationId = organizationId;
            this.dbName = dbName;
            this.pool = pool;
            this.createdAt = createdAt;
            this.lastAccessedAt = lastAccessedAt;
        }
    }

    private static final class HikariManagedPool implements ManagedPool {
        private final HikariDataSource hikari;
        private final int maxPoolSize;

        private HikariManagedPool(HikariDataSource hikari, int maxPoolSize) {
            this.hikari = hikari;
            this.maxPoolSize = maxPoolSize;
        }

        @Override
        public DataSource dataSource() {
            return hikari;
        }

        @Override
        public int maxPoolSize() {
            return maxPoolSize;
        }

        @Override
        public int minimumIdle() {
            return hikari.getMinimumIdle();
        }

        @Override
        public boolean isClosed() {
            return hikari.isClosed();
        }

        @Override
        public void close() {
            hikari.close();
        }
    }
}
