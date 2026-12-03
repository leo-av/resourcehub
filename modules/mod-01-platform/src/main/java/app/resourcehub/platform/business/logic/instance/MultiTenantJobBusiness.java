package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.business.structs.TenantExpirationJobReport;
import app.resourcehub.platform.business.structs.TenantExpirationPort;
import app.resourcehub.platform.repository.logic.local.OrganizationRepository;
import app.resourcehub.platform.repository.logic.local.TenantConnectionRepository;
import app.resourcehub.platform.repository.structs.StoredOrganization;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import javax.sql.DataSource;

public class MultiTenantJobBusiness {

    private static final String OP_EXPIRATION_JOB = "TENANT_PENDING_EXPIRATION_JOB";

    private final OrganizationRepository organizationRepository;
    private final TenantConnectionRepository tenantConnectionRepository;
    private final PlatformAuditBusiness auditBusiness;
    private final Clock clock;
    private final TenantExpirationPort tenantExpirationExecutor;

    public MultiTenantJobBusiness(
        OrganizationRepository organizationRepository,
        TenantConnectionRepository tenantConnectionRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock
    ) {
        this(organizationRepository, tenantConnectionRepository, auditBusiness, clock, null);
    }

    public MultiTenantJobBusiness(
        OrganizationRepository organizationRepository,
        TenantConnectionRepository tenantConnectionRepository,
        PlatformAuditBusiness auditBusiness,
        Clock clock,
        TenantExpirationPort tenantExpirationExecutor
    ) {
        if (organizationRepository == null) {
            throw new IllegalArgumentException("organizationRepository is mandatory");
        }
        this.organizationRepository = organizationRepository;
        this.tenantConnectionRepository = tenantConnectionRepository;
        this.auditBusiness = auditBusiness;
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.tenantExpirationExecutor = tenantExpirationExecutor != null
            ? tenantExpirationExecutor
            : (org, now, corrId) -> executeJdbcExpiration(
                Objects.requireNonNull(this.tenantConnectionRepository, "tenantConnectionRepository is mandatory")
                    .openTenantDataSource(org.id()),
                org.id(),
                now,
                corrId
            );
    }

    public TenantExpirationJobReport expirePendingReservationsAcrossActiveTenants(
        ActorContext actor,
        Instant now,
        String correlationId
    ) {
        assertAuthorizedActor(actor);

        Instant effectiveNow = now != null ? now : clock.instant();
        String effectiveCorrelationId = (correlationId == null || correlationId.isBlank())
            ? UuidV7Utils.generate().toString()
            : correlationId;

        List<StoredOrganization> activeOrgs = organizationRepository.findAll().stream()
            .filter(org -> "ACTIVE".equals(org.status()))
            .toList();

        int succeeded = 0;
        int failed = 0;
        int totalExpired = 0;
        List<String> failureDetails = new ArrayList<>();

        for (StoredOrganization org : activeOrgs) {
            try {
                int expiredCount = tenantExpirationExecutor.expirePendingReservations(
                    org,
                    effectiveNow,
                    effectiveCorrelationId
                );
                succeeded++;
                totalExpired += Math.max(0, expiredCount);
            } catch (RuntimeException ex) {
                failed++;
                String reason = ex.getMessage() != null ? ex.getMessage() : ex.getClass().getSimpleName();
                failureDetails.add(org.slug() + ": " + reason);
            }
        }

        if (auditBusiness != null) {
            auditBusiness.record(
                effectiveCorrelationId,
                actor.actorType() == ActorType.PLATFORM_ADMIN ? actor.userId() : null,
                null,
                OP_EXPIRATION_JOB,
                failed == 0 ? "ACCEPTED" : "REJECTED",
                failed == 0 ? null : ErrorCode.INTERNAL_ERROR.name(),
                "{\"activeOrganizationsScanned\":" + activeOrgs.size()
                    + ",\"succeeded\":" + succeeded
                    + ",\"failed\":" + failed
                    + ",\"expired\":" + totalExpired + "}"
            );
        }

        return new TenantExpirationJobReport(
            activeOrgs.size(),
            succeeded,
            failed,
            totalExpired,
            failureDetails
        );
    }

    private static int executeJdbcExpiration(
        DataSource dataSource,
        UUID organizationId,
        Instant now,
        String correlationId
    ) {
        String expireSql = """
            WITH expired_headers AS (
                UPDATE reservations.reservation
                SET status = 'EXPIRED',
                    pending_reason = NULL,
                    expires_at = NULL,
                    version = version + 1,
                    updated_at = ?
                WHERE status = 'PENDING'
                  AND expires_at <= ?
                RETURNING id, holder_id, origin_scope, version, updated_at
            ),
            released_lines AS (
                UPDATE reservations.reservation_line rl
                SET status = 'RELEASED'
                FROM expired_headers eh
                WHERE rl.reservation_id = eh.id
                  AND rl.status = 'ACTIVE'
            )
            SELECT id FROM expired_headers
            """;
        String outboxCheckSql = "SELECT to_regclass('events.domain_event_outbox') IS NOT NULL";
        String insertOutboxSql = """
            INSERT INTO events.domain_event_outbox (
                id, organization_id, aggregate_type, aggregate_id, event_type,
                schema_version, payload_json, correlation_id, publish_status,
                retry_count, next_attempt_at, occurred_at, published_at
            ) VALUES (?, ?, 'RESERVATION', ?, 'RESERVATION_EXPIRED', 1, CAST(? AS JSONB), ?, 'PENDING', 0, ?, ?, NULL)
            """;
        try (Connection conn = dataSource.getConnection()) {
            boolean prevAutoCommit = conn.getAutoCommit();
            conn.setAutoCommit(false);
            try {
                List<UUID> expiredIds = new ArrayList<>();
                try (PreparedStatement ps = conn.prepareStatement(expireSql)) {
                    Timestamp tsNow = Timestamp.from(now);
                    ps.setTimestamp(1, tsNow);
                    ps.setTimestamp(2, tsNow);
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            expiredIds.add((UUID) rs.getObject("id"));
                        }
                    }
                }
                if (!expiredIds.isEmpty() && outboxTableExists(conn, outboxCheckSql)) {
                    Timestamp tsNow = Timestamp.from(now);
                    try (PreparedStatement psOutbox = conn.prepareStatement(insertOutboxSql)) {
                        for (UUID reservationId : expiredIds) {
                            psOutbox.setObject(1, UuidV7Utils.generate());
                            psOutbox.setObject(2, organizationId);
                            psOutbox.setObject(3, reservationId);
                            psOutbox.setString(
                                4,
                                "{\"reservationId\":\"" + reservationId + "\",\"status\":\"EXPIRED\"}"
                            );
                            psOutbox.setString(5, correlationId);
                            psOutbox.setTimestamp(6, tsNow);
                            psOutbox.setTimestamp(7, tsNow);
                            psOutbox.addBatch();
                        }
                        psOutbox.executeBatch();
                    }
                }
                conn.commit();
                return expiredIds.size();
            } catch (SQLException | RuntimeException ex) {
                conn.rollback();
                throw ex;
            } finally {
                conn.setAutoCommit(prevAutoCommit);
            }
        } catch (SQLException ex) {
            throw new IllegalStateException("Failed executing tenant expiration job for " + organizationId, ex);
        }
    }

    private static boolean outboxTableExists(Connection conn, String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql); ResultSet rs = ps.executeQuery()) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private static void assertAuthorizedActor(ActorContext actor) {
        if (actor == null) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        boolean isPa = actor.actorType() == ActorType.PLATFORM_ADMIN
            && actor.operationalScope() == OperationalScope.PLATFORM
            && "PA".equals(actor.actorRole());
        boolean isSys = actor.actorType() == ActorType.SYSTEM
            && actor.operationalScope() == OperationalScope.SYSTEM;
        if (!isPa && !isSys) {
            throw new PlatformBusinessException(
                ErrorCode.NO_PERMISSION,
                "Multi-tenant pending expiration job requires ACT-PA or ACT-SYS"
            );
        }
    }
}
