package app.resourcehub.runtime.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "resourcehub")
public class RuntimeProperties {

    private String defaultTenantSlug = "resourcehub-demo";
    private final Db db = new Db();
    private final ProvisioningAdmin provisioningAdmin = new ProvisioningAdmin();
    private final DevSeed devSeed = new DevSeed();

    public String getDefaultTenantSlug() {
        return defaultTenantSlug;
    }

    public void setDefaultTenantSlug(String defaultTenantSlug) {
        this.defaultTenantSlug = defaultTenantSlug;
    }

    public Db getDb() {
        return db;
    }

    public ProvisioningAdmin getProvisioningAdmin() {
        return provisioningAdmin;
    }

    public DevSeed getDevSeed() {
        return devSeed;
    }

    public static final class Db {

        private String jdbcUrl;
        private String host = "localhost";
        private int port = 5432;
        private String name = "resourcehub";
        private String sslmode = "require";
        private String username = "dba_api";
        private String password = "";
        private int maxPoolSize = 5;
        private long idleTimeoutMs = 60000L;
        private long connectionTimeoutMs = 15000L;

        public String resolveJdbcUrl() {
            if (jdbcUrl != null && !jdbcUrl.isBlank()) {
                return jdbcUrl.trim();
            }
            return "jdbc:postgresql://" + host.trim() + ":" + port + "/" + name.trim()
                + "?sslmode=" + sslmode.trim() + "&ApplicationName=resourcehub-modulith";
        }

        public String getJdbcUrl() {
            return jdbcUrl;
        }

        public void setJdbcUrl(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        public String getHost() {
            return host;
        }

        public void setHost(String host) {
            this.host = host;
        }

        public int getPort() {
            return port;
        }

        public void setPort(int port) {
            this.port = port;
        }

        public String getName() {
            return name;
        }

        public void setName(String name) {
            this.name = name;
        }

        public String getSslmode() {
            return sslmode;
        }

        public void setSslmode(String sslmode) {
            this.sslmode = sslmode;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }

        public int getMaxPoolSize() {
            return maxPoolSize;
        }

        public void setMaxPoolSize(int maxPoolSize) {
            this.maxPoolSize = maxPoolSize;
        }

        public long getIdleTimeoutMs() {
            return idleTimeoutMs;
        }

        public void setIdleTimeoutMs(long idleTimeoutMs) {
            this.idleTimeoutMs = idleTimeoutMs;
        }

        public long getConnectionTimeoutMs() {
            return connectionTimeoutMs;
        }

        public void setConnectionTimeoutMs(long connectionTimeoutMs) {
            this.connectionTimeoutMs = connectionTimeoutMs;
        }
    }

    public static final class ProvisioningAdmin {

        private boolean enabled;
        private String jdbcUrl;
        private String username = "admin";
        private String password = "";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getJdbcUrl() {
            return jdbcUrl;
        }

        public void setJdbcUrl(String jdbcUrl) {
            this.jdbcUrl = jdbcUrl;
        }

        public String getUsername() {
            return username;
        }

        public void setUsername(String username) {
            this.username = username;
        }

        public String getPassword() {
            return password;
        }

        public void setPassword(String password) {
            this.password = password;
        }
    }

    public static final class DevSeed {

        private boolean enabled;
        private String platformAdminEmail = "pa@resourcehub.app";
        private String platformAdminPassword = "Platform2026!";
        private String tenantUserPassword = "Password123!";

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public String getPlatformAdminEmail() {
            return platformAdminEmail;
        }

        public void setPlatformAdminEmail(String platformAdminEmail) {
            this.platformAdminEmail = platformAdminEmail;
        }

        public String getPlatformAdminPassword() {
            return platformAdminPassword;
        }

        public void setPlatformAdminPassword(String platformAdminPassword) {
            this.platformAdminPassword = platformAdminPassword;
        }

        public String getTenantUserPassword() {
            return tenantUserPassword;
        }

        public void setTenantUserPassword(String tenantUserPassword) {
            this.tenantUserPassword = tenantUserPassword;
        }
    }
}
