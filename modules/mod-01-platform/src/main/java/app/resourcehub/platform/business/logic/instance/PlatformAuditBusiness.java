package app.resourcehub.platform.business.logic.instance;

import app.resourcehub.platform.business.structs.PlatformAuditEntry;
import app.resourcehub.platform.business.structs.PlatformAuditPage;
import app.resourcehub.platform.business.structs.PlatformBusinessException;
import app.resourcehub.platform.repository.logic.local.PlatformAuditRepository;
import app.resourcehub.platform.repository.structs.StoredPlatformAuditEntry;
import app.resourcehub.shared.business.structs.ActorContext;
import app.resourcehub.shared.business.structs.ActorType;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.structs.OperationalScope;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.time.Clock;
import java.util.List;
import java.util.UUID;

public class PlatformAuditBusiness {

    private static final int DEFAULT_PAGE = 1;
    private static final int DEFAULT_SIZE = 20;
    private static final int MAX_SIZE = 100;

    private final PlatformAuditRepository auditRepository;
    private final Clock clock;

    public PlatformAuditBusiness(PlatformAuditRepository auditRepository, Clock clock) {
        if (auditRepository == null) {
            throw new IllegalArgumentException("auditRepository must not be null");
        }
        this.auditRepository = auditRepository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public PlatformAuditEntry record(
        String correlationId,
        UUID platformAdminId,
        UUID targetOrganizationId,
        String operationCode,
        String outcome,
        String rejectionCategory,
        String detailsJson
    ) {
        String effectiveCorrelation = (correlationId == null || correlationId.isBlank())
            ? UuidV7Utils.generate().toString()
            : correlationId.trim();
        StoredPlatformAuditEntry stored = auditRepository.insert(new StoredPlatformAuditEntry(
            UuidV7Utils.generate(),
            effectiveCorrelation,
            platformAdminId,
            targetOrganizationId,
            operationCode,
            outcome,
            rejectionCategory,
            detailsJson != null ? detailsJson : "{}",
            clock.instant()
        ));
        return mapToDomain(stored);
    }

    public PlatformAuditPage listAuditLogs(ActorContext actor, int page, int size) {
        assertPlatformAdmin(actor);
        int effectivePage = page <= 0 ? DEFAULT_PAGE : page;
        int effectiveSize = size <= 0 ? DEFAULT_SIZE : Math.min(size, MAX_SIZE);
        int offset = (effectivePage - 1) * effectiveSize;
        long total = auditRepository.countAll();
        int totalPages = total == 0 ? 0 : (int) ((total + effectiveSize - 1) / effectiveSize);
        List<PlatformAuditEntry> items = auditRepository.findPage(effectiveSize, offset).stream()
            .map(PlatformAuditBusiness::mapToDomain)
            .toList();
        return new PlatformAuditPage(items, effectivePage, effectiveSize, total, totalPages);
    }

    public static void assertPlatformAdmin(ActorContext actor) {
        if (actor == null) {
            throw new PlatformBusinessException(ErrorCode.UNAUTHENTICATED, "Authentication required");
        }
        if (actor.actorType() != ActorType.PLATFORM_ADMIN
            || actor.operationalScope() != OperationalScope.PLATFORM
            || !"PA".equals(actor.actorRole())) {
            throw new PlatformBusinessException(
                ErrorCode.NO_PERMISSION,
                "Platform administration operation requires ACT-PA"
            );
        }
    }

    private static PlatformAuditEntry mapToDomain(StoredPlatformAuditEntry stored) {
        return new PlatformAuditEntry(
            stored.id(),
            stored.correlationId(),
            stored.platformAdminId(),
            stored.targetOrganizationId(),
            stored.operationCode(),
            stored.outcome(),
            stored.rejectionCategory(),
            stored.detailsJson(),
            stored.occurredAt()
        );
    }
}
