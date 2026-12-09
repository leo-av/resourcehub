package app.resourcehub.runtime.config;

import app.resourcehub.access.business.structs.UserSummary;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import app.resourcehub.platform.business.structs.Organization;
import app.resourcehub.platform.business.structs.OrganizationSettings;
import app.resourcehub.reservations.business.structs.ReservationActorSummary;
import app.resourcehub.reservations.business.structs.SeriesLimits;
import app.resourcehub.reservations.business.structs.WaitlistSettings;
import app.resourcehub.resources.business.structs.CatalogResource;
import app.resourcehub.resources.business.structs.ResourceStatus;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.OrganizationContext;
import app.resourcehub.shared.business.structs.SharedDomainException;
import app.resourcehub.traceability.business.structs.AuditActorSummary;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import javax.sql.DataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class ModulithLifecycleConfig implements WebMvcConfigurer {

    private static final Logger LOG = LoggerFactory.getLogger(ModulithLifecycleConfig.class);

    private final RuntimeProperties properties;
    private HikariDataSource dataSource;
    private Clock clock;

    public ModulithLifecycleConfig(RuntimeProperties properties) {
        this.properties = properties;
    }

    @Bean
    public Clock systemUtcClock() {
        if (this.clock == null) {
            this.clock = Clock.systemUTC();
        }
        return this.clock;
    }

    @Bean
    public DataSource resourceHubDataSource() {
        if (this.dataSource == null) {
            this.dataSource = createHikariDataSource(properties.getDb());
        }
        return this.dataSource;
    }

    @PostConstruct
    public void initializeModulith() {
        Clock effectiveClock = systemUtcClock();
        DataSource ds = resourceHubDataSource();

        terminateQuietly();

        RuntimeProperties.ProvisioningAdmin adminProps = properties.getProvisioningAdmin();
        if (adminProps.isEnabled() && adminProps.getJdbcUrl() != null && !adminProps.getJdbcUrl().isBlank()) {
            LOG.info("Inicializando MOD-01 con aprovisionamiento administrativo multi-BD habilitado.");
            app.resourcehub.platform.XF.init(
                ds,
                adminProps.getJdbcUrl(),
                adminProps.getUsername(),
                adminProps.getPassword(),
                effectiveClock,
                null,
                null
            );
        } else {
            LOG.info("Inicializando MOD-01 en modo estricto dba_api (BD unica {}).", properties.getDb().getName());
            app.resourcehub.platform.XF.init(ds, null, null, null, effectiveClock, null, null);
        }

        app.resourcehub.access.XF.init(
            ds,
            effectiveClock,
            orgId -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(OrganizationSettings::allowStandardUserSpaceBooking)
                .orElse(Boolean.FALSE),
            event -> app.resourcehub.resources.business.B.resources()
                .onUserPersonLinkDisabled(event.userId(), event.linkedPersonResourceId()),
            personId -> app.resourcehub.resources.business.B.resources()
                .getResourceDescriptor(personId)
                .status() == ResourceStatus.AVAILABLE
        );

        app.resourcehub.resources.XF.init(
            ds,
            effectiveClock,
            userId -> app.resourcehub.access.business.B.users().isUserActive(userId)
        );
        app.resourcehub.resources.business.B.resources().registerMaxResourceDepthSupplier(
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(settings -> (int) settings.maxResourceDepth())
                .orElse(3)
        );

        app.resourcehub.availability.XF.init(ds, effectiveClock);

        app.resourcehub.traceability.XF.init(ds, effectiveClock, actorIds -> {
            Map<UUID, UserSummary> summaries = app.resourcehub.access.business.B.auth()
                .resolveUserSummaries(actorIds);
            Map<UUID, AuditActorSummary> result = new HashMap<>();
            for (Map.Entry<UUID, UserSummary> entry : summaries.entrySet()) {
                UserSummary summary = entry.getValue();
                result.put(
                    entry.getKey(),
                    new AuditActorSummary(summary.userId(), summary.fullName(), summary.anonymized())
                );
            }
            return result;
        });

        app.resourcehub.events.XF.init(
            ds,
            effectiveClock,
            this::dispatchDomainEvent,
            null,
            null
        );

        app.resourcehub.reservations.XF.init(
            ds,
            effectiveClock,
            resourceId -> {
                CatalogResource resource = app.resourcehub.resources.business.B.resources()
                    .getResourceDescriptor(resourceId);
                return app.resourcehub.resources.business.B.resourceTypes()
                    .findById(resource.resourceTypeId())
                    .orElseThrow()
                    .nature();
            },
            userId -> app.resourcehub.access.business.B.users().isUserActive(userId),
            actorIds -> {
                Map<UUID, UserSummary> summaries = app.resourcehub.access.business.B.auth()
                    .resolveUserSummaries(actorIds);
                Map<UUID, ReservationActorSummary> result = new HashMap<>();
                for (Map.Entry<UUID, UserSummary> entry : summaries.entrySet()) {
                    UserSummary summary = entry.getValue();
                    result.put(
                        entry.getKey(),
                        new ReservationActorSummary(summary.userId(), summary.fullName(), summary.anonymized())
                    );
                }
                return result;
            },
            notification -> LOG.info(
                "Notificacion de cancelacion de sesion profesional emitida para reserva {}",
                notification.reservationId()
            ),
            notification -> LOG.info(
                "Notificacion de bloqueo forzado D-44 emitida para reserva {}",
                notification.reservationId()
            ),
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(OrganizationSettings::approvalExpirationWindowHours)
                .orElse(24),
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> new SeriesLimits(s.seriesMaxHorizonDays(), s.seriesMaxOccurrences()))
                .orElse(SeriesLimits.DEFAULT),
            () -> app.resourcehub.platform.business.B.orgSettings()
                .findCurrentOrgSettings()
                .map(s -> new WaitlistSettings(s.waitlistMaxEntries(), s.waitlistOfferWindowMinutes()))
                .orElse(WaitlistSettings.DEFAULT)
        );

        app.resourcehub.gateway.XF.init(
            () -> app.resourcehub.platform.business.B.errorCatalog().loadErrorCatalog(),
            effectiveClock,
            this::validateAnyToken,
            personId -> app.resourcehub.resources.business.B.resources()
                .getResourceDescriptor(personId)
                .status() == ResourceStatus.AVAILABLE,
            host -> true,
            audit -> LOG.debug(
                "COMP-GW security audit: {} path={} outcome={}",
                audit.requestId(),
                audit.path(),
                audit.errorCode()
            ),
            slug -> lookupOrganizationHost(slug, effectiveClock),
            Duration.ofSeconds(30)
        );

        LOG.info("ResourceHub Modulith XF inicializado (COMP-GW + MOD-01..MOD-08).");
    }

    @PreDestroy
    public void shutdownModulith() {
        terminateQuietly();
        if (this.dataSource != null && !this.dataSource.isClosed()) {
            this.dataSource.close();
        }
    }

    @Override
    public void addCorsMappings(CorsRegistry registry) {
        registry.addMapping("/**")
            .allowedOriginPatterns("http://localhost:*", "http://*.localhost:*", "http://127.0.0.1:*")
            .allowedMethods("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
            .allowedHeaders("*")
            .exposedHeaders("X-Request-Id")
            .maxAge(3600L);
    }

    private void dispatchDomainEvent(DomainEventEnvelope envelope) {
        Optional<Organization> org = app.resourcehub.platform.business.B.organization()
            .findBySlug(properties.getDefaultTenantSlug());
        org.ifPresent(found -> app.resourcehub.reservations.business.B.waitlist().onDomainEvent(
            envelope,
            new OrganizationContext(found.id(), found.slug(), found.initialTimeZoneId())
        ));
    }

    private ActorContext validateAnyToken(String token) {
        try {
            return app.resourcehub.access.business.B.auth().validateToken(token);
        } catch (SharedDomainException tenantError) {
            return app.resourcehub.platform.business.B.platformAuth().validateToken(token);
        }
    }

    private Optional<CachedOrganizationHost> lookupOrganizationHost(String slug, Clock effectiveClock) {
        return app.resourcehub.platform.business.B.organization()
            .findBySlug(slug)
            .map(org -> new CachedOrganizationHost(
                org.id(),
                org.slug(),
                org.status().name(),
                effectiveClock.instant()
            ));
    }

    private static void terminateQuietly() {
        app.resourcehub.gateway.XF.terminate();
        app.resourcehub.reservations.XF.terminate();
        app.resourcehub.events.XF.terminate();
        app.resourcehub.traceability.XF.terminate();
        app.resourcehub.availability.XF.terminate();
        app.resourcehub.resources.XF.terminate();
        app.resourcehub.access.XF.terminate();
        app.resourcehub.platform.XF.terminate();
    }

    private static HikariDataSource createHikariDataSource(RuntimeProperties.Db db) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(db.resolveJdbcUrl());
        config.setUsername(db.getUsername());
        config.setPassword(db.getPassword());
        config.setPoolName("resourcehub-dba-api");
        config.setMinimumIdle(0);
        config.setMaximumPoolSize(Math.max(2, db.getMaxPoolSize()));
        config.setIdleTimeout(Math.max(10000L, db.getIdleTimeoutMs()));
        config.setConnectionTimeout(Math.max(3000L, db.getConnectionTimeoutMs()));
        config.setInitializationFailTimeout(-1L);
        return new HikariDataSource(config);
    }
}
