package app.resourcehub.gateway;

import app.resourcehub.gateway.api.A;
import app.resourcehub.gateway.api.structs.GatewayResponse;
import app.resourcehub.gateway.business.B;
import app.resourcehub.gateway.business.logic.instance.HostRoutingBusiness;
import app.resourcehub.gateway.business.structs.GatewayBusinessException;
import app.resourcehub.gateway.business.structs.GatewayRequest;
import app.resourcehub.gateway.business.structs.GatewaySecurityAudit;
import app.resourcehub.gateway.business.structs.ResolvedTenantHost;
import app.resourcehub.gateway.repository.R;
import app.resourcehub.gateway.repository.logic.local.OrgStatusCacheRepository;
import app.resourcehub.gateway.repository.structs.CachedOrganizationHost;
import app.resourcehub.platform.business.structs.ErrorCatalogEntry;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

@DisplayName("TT-035 [PRU-04 / PRU-07 / PRU-SEG-02 / D-43] — Multi-Host Routing y Aislamiento Cross-Tenant")
class MultiHostRoutingIsolationTest {

    private static final Instant T0 = Instant.parse("2026-12-01T14:00:00Z");
    private static final UUID ORG_ALFA = UUID.fromString("01936a00-0010-7000-8000-000000000001");
    private static final UUID ORG_BETA = UUID.fromString("01936a00-0010-7000-8000-000000000002");
    private static final UUID ORG_SUSPENDED = UUID.fromString("01936a00-0010-7000-8000-000000000003");
    private static final UUID ORG_PROVISIONING = UUID.fromString("01936a00-0010-7000-8000-000000000004");

    private MutableClock clock;
    private Map<String, CachedOrganizationHost> directory;
    private AtomicInteger lookupCount;
    private List<GatewaySecurityAudit> securityAudits;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        lookupCount = new AtomicInteger();
        securityAudits = new ArrayList<>();
        directory = new HashMap<>();
        directory.put("org-alfa", new CachedOrganizationHost(ORG_ALFA, "org-alfa", "ACTIVE", T0));
        directory.put("org-beta", new CachedOrganizationHost(ORG_BETA, "org-beta", "ACTIVE", T0));
        directory.put("org-susp", new CachedOrganizationHost(ORG_SUSPENDED, "org-susp", "SUSPENDED", T0));
        directory.put("org-prov", new CachedOrganizationHost(ORG_PROVISIONING, "org-prov", "PROVISIONING", T0));

        XF.init(
            () -> List.of(
                catEntry(ErrorCode.OK, 0, 0, 200, "OK"),
                catEntry(ErrorCode.ORGANIZATION_NOT_ACTIVE, 200005, 20, 403, "Organizacion inactiva"),
                catEntry(ErrorCode.NOT_FOUND, 300001, 30, 404, "No encontrado")
            ),
            clock,
            token -> {
                if ("jwt-alfa".equals(token)) {
                    return new ActorContext(
                        UUID.randomUUID(), ORG_ALFA, ActorType.USER, "US",
                        OperationalScope.AMB_01_CLIENT, null, Set.of()
                    );
                }
                return null;
            },
            personId -> true,
            host -> true,
            securityAudits::add,
            slug -> {
                lookupCount.incrementAndGet();
                return Optional.ofNullable(directory.get(slug));
            },
            Duration.ofSeconds(10)
        );
    }

    @AfterEach
    void tearDown() {
        XF.terminate();
    }

    @Test
    @DisplayName("D-43: Resuelve platform.resourcehub.app, {orgSlug}.resourcehub.app y rechaza hosts no ACTIVE con 403/200005")
    void shouldResolveHostsWithCacheTtlAndRejectInactiveTenants() {
        assertThat(B.hostRouting().isPlatformHost("PLATFORM.resourcehub.app:8443")).isTrue();
        assertThat(B.hostRouting().isPlatformHost(null)).isFalse();
        assertThat(B.hostRouting().isPlatformHost("   ")).isFalse();
        assertThat(B.hostRouting().extractTenantSlug("org-alfa.resourcehub.app:443")).contains("org-alfa");
        assertThat(B.hostRouting().extractTenantSlug("platform.resourcehub.app")).isEmpty();
        assertThat(B.hostRouting().extractTenantSlug("bad_slug!.resourcehub.app")).isEmpty();
        assertThat(B.hostRouting().extractTenantSlug("evil.otherdomain.com")).isEmpty();
        assertThat(B.hostRouting().extractTenantSlug(null)).isEmpty();

        ResolvedTenantHost platform = B.hostRouting().resolveTenantHost("platform.resourcehub.app");
        assertThat(platform.platformHost()).isTrue();
        assertThat(platform.organizationId()).isNull();

        ResolvedTenantHost alfa = B.hostRouting().resolveTenantHost("org-alfa.resourcehub.app");
        assertThat(alfa.platformHost()).isFalse();
        assertThat(alfa.organizationId()).isEqualTo(ORG_ALFA);
        assertThat(R.orgStatusCache().cachedCount()).isEqualTo(1);
        assertThat(lookupCount.get()).isEqualTo(1);

        // Cache hit within TTL
        clock.advance(Duration.ofSeconds(5));
        B.hostRouting().resolveTenantHost("org-alfa.resourcehub.app");
        assertThat(lookupCount.get()).isEqualTo(1);

        // Cache expires after TTL -> refreshes cleanly
        clock.advance(Duration.ofSeconds(10));
        B.hostRouting().resolveTenantHost("org-alfa.resourcehub.app");
        assertThat(lookupCount.get()).isEqualTo(2);

        // Explicit invalidation forces reload
        R.orgStatusCache().invalidate("org-alfa");
        R.orgStatusCache().invalidate(null);
        R.orgStatusCache().invalidate(" ");
        B.hostRouting().resolveTenantHost("org-alfa.resourcehub.app");
        assertThat(lookupCount.get()).isEqualTo(3);
        R.orgStatusCache().invalidateAll();
        assertThat(R.orgStatusCache().cachedCount()).isZero();

        // SUSPENDED & PROVISIONING hosts throw ORGANIZATION_NOT_ACTIVE (403 / 200005)
        for (String blockedHost : List.of("org-susp.resourcehub.app", "org-prov.resourcehub.app")) {
            GatewayBusinessException ex = catchThrowableOfType(
                () -> B.hostRouting().resolveTenantHost(blockedHost),
                GatewayBusinessException.class
            );
            assertThat(ex.getErrorCode()).isEqualTo(ErrorCode.ORGANIZATION_NOT_ACTIVE);
        }

        // Unconfigured HostRoutingBusiness & OrgStatusCacheRepository edge branches
        HostRoutingBusiness unconfigured = new HostRoutingBusiness();
        assertThat(unconfigured.isHostResolutionConfigured()).isFalse();
        assertThat(catchThrowableOfType(
            () -> unconfigured.resolveTenantHost("org-alfa.resourcehub.app"),
            GatewayBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);
        assertThat(catchThrowableOfType(
            () -> new HostRoutingBusiness(new OrgStatusCacheRepository()).resolveTenantHost("org-alfa.resourcehub.app"),
            GatewayBusinessException.class
        ).getErrorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        OrgStatusCacheRepository edgeCache = new OrgStatusCacheRepository(
            s -> "null-opt".equals(s) ? null : Optional.empty(),
            Duration.ofSeconds(-1),
            null
        );
        assertThat(edgeCache.findBySlug(null)).isEmpty();
        assertThat(edgeCache.findBySlug(" ")).isEmpty();
        assertThat(edgeCache.findBySlug("null-opt")).isEmpty();
        assertThat(edgeCache.findBySlug("missing")).isEmpty();
        assertThat(new OrgStatusCacheRepository().findBySlug("any")).isEmpty();

        OrgStatusCacheRepository zeroTtlCache = new OrgStatusCacheRepository(
            s -> Optional.of(new CachedOrganizationHost(ORG_ALFA, s, "ACTIVE", null)),
            Duration.ZERO,
            clock
        );
        assertThat(zeroTtlCache.findBySlug("org-alfa")).isPresent();
        assertThat(zeroTtlCache.findBySlug("org-alfa")).isPresent(); // zero TTL always refreshes

        // Gateway enforcePerimeter rejects SUSPENDED host before authenticating with 403 / 200005
        GatewayResponse<Void> suspResp = A.edgeGateway().enforcePerimeter(
            new GatewayRequest("org-susp.resourcehub.app", "/api/v1/app/resources", "GET", Map.of(), null)
        ).orElseThrow();
        assertThat(suspResp.httpStatus()).isEqualTo(403);
        assertThat(suspResp.body().code()).isEqualTo(200005);
    }

    @Test
    @DisplayName("PRU-SEG-02 [AC-002]: JWT de org-alfa contra host org-beta.resourcehub.app devuelve 404/300001 y audita")
    void shouldRejectCrossTenantJwtAgainstDifferentHostWith404AndAudit() {
        GatewayResponse<Void> crossTenantResp = A.edgeGateway().enforcePerimeter(
            new GatewayRequest(
                "org-beta.resourcehub.app",
                "/api/v1/app/reservations",
                "POST",
                Map.of("Authorization", "Bearer jwt-alfa", "X-Request-Id", "req-cross-01"),
                null
            )
        ).orElseThrow();

        assertThat(crossTenantResp.httpStatus()).isEqualTo(404);
        assertThat(crossTenantResp.body().code()).isEqualTo(300001);
        assertThat(crossTenantResp.requestId()).isEqualTo("req-cross-01");
        assertThat(securityAudits).isNotEmpty();
        assertThat(securityAudits.getLast().errorCode()).isEqualTo(ErrorCode.NOT_FOUND);

        // Unknown host & malformed host -> 404 / 300001
        for (String badHost : List.of("ghost-org.resourcehub.app", "malformed.domain.org")) {
            GatewayResponse<Void> badResp = A.edgeGateway().enforcePerimeter(
                new GatewayRequest(badHost, "/api/v1/app/resources", "GET", Map.of("Authorization", "Bearer jwt-alfa"), null)
            ).orElseThrow();
            assertThat(badResp.httpStatus()).isEqualTo(404);
            assertThat(badResp.body().code()).isEqualTo(300001);
        }

        // Same-tenant host -> allowed
        assertThat(A.edgeGateway().enforcePerimeter(
            new GatewayRequest(
                "org-alfa.resourcehub.app",
                "/api/v1/app/resources",
                "GET",
                Map.of("Authorization", "Bearer jwt-alfa"),
                null
            )
        )).isEmpty();
    }

    private static ErrorCatalogEntry catEntry(ErrorCode code, int numeric, int family, int http, String msg) {
        return new ErrorCatalogEntry(
            UUID.randomUUID(), code, numeric, (short) family, (short) 0, (short) http, msg, true, T0, T0
        );
    }

    private static final class MutableClock extends Clock {

        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        private void advance(Duration d) {
            this.current = this.current.plus(d);
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }
}
