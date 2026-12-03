package app.resourcehub.events.business.logic.instance;

import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.IdempotencyDecision;
import app.resourcehub.events.business.structs.IdempotencyStatus;
import app.resourcehub.events.business.utils.PayloadHashUtils;
import app.resourcehub.events.repository.logic.local.IdempotencyRepository;
import app.resourcehub.events.repository.structs.StoredIdempotentOperation;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

public class IdempotencyBusiness {

    private static final String OUTCOME_IN_PROGRESS = "IN_PROGRESS";
    private static final int MAX_ACTOR_LEN = 100;
    private static final int MAX_OP_LEN = 60;
    private static final int MAX_KEY_LEN = 128;

    private final IdempotencyRepository repository;
    private final Clock clock;

    public IdempotencyBusiness(IdempotencyRepository repository, Clock clock) {
        if (repository == null) {
            throw new IllegalArgumentException("repository must not be null");
        }
        this.repository = repository;
        this.clock = clock != null ? clock : Clock.systemUTC();
    }

    public IdempotencyDecision checkOrStartIdempotentOp(
        String actorId,
        String operationCode,
        String idempotencyKey,
        String canonicalPayload,
        Duration ttl
    ) {
        String cleanActor = requireBounded(actorId, MAX_ACTOR_LEN, "actorId");
        String cleanOp = requireBounded(operationCode, MAX_OP_LEN, "operationCode");
        String cleanKey = requireBounded(idempotencyKey, MAX_KEY_LEN, "idempotencyKey");
        if (ttl == null || ttl.isZero() || ttl.isNegative()) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "ttl must be strictly positive");
        }

        String hash = PayloadHashUtils.sha256Hex(canonicalPayload);
        Instant now = clock.instant();
        StoredIdempotentOperation candidate = new StoredIdempotentOperation(
            UuidV7Utils.generate(),
            cleanActor,
            cleanOp,
            cleanKey,
            hash,
            OUTCOME_IN_PROGRESS,
            "{}",
            now,
            now.plus(ttl)
        );

        if (repository.tryInsertInProgress(candidate)) {
            return new IdempotencyDecision(IdempotencyStatus.STARTED, false, null, null, hash);
        }

        StoredIdempotentOperation existing = repository.findByActorOpAndKey(cleanActor, cleanOp, cleanKey)
            .orElseThrow(() -> new EventsBusinessException(
                ErrorCode.EVENTS_IDEMPOTENCY_IN_PROGRESS,
                "Concurrent idempotency collision"
            ));

        if (!existing.expiresAt().isAfter(now)) {
            if (repository.replaceExpiredInProgress(candidate, now)) {
                return new IdempotencyDecision(IdempotencyStatus.STARTED, false, null, null, hash);
            }
            existing = repository.findByActorOpAndKey(cleanActor, cleanOp, cleanKey)
                .orElseThrow(() -> new EventsBusinessException(
                    ErrorCode.EVENTS_IDEMPOTENCY_IN_PROGRESS,
                    "Concurrent idempotency renewal collision"
                ));
        }

        if (!existing.payloadHash().equals(hash)) {
            throw new EventsBusinessException(
                ErrorCode.EVENTS_IDEMPOTENCY_CONFLICT,
                "Idempotency-Key reused with different request payload"
            );
        }
        if (OUTCOME_IN_PROGRESS.equals(existing.responseOutcome())) {
            throw new EventsBusinessException(
                ErrorCode.EVENTS_IDEMPOTENCY_IN_PROGRESS,
                "Operation with this Idempotency-Key is still in progress"
            );
        }

        return new IdempotencyDecision(
            IdempotencyStatus.REPLAYED,
            true,
            existing.responseOutcome(),
            existing.responseBodyJson(),
            hash
        );
    }

    public StoredIdempotentOperation completeIdempotentOp(
        String actorId,
        String operationCode,
        String idempotencyKey,
        String responseOutcome,
        String responseBodyJson
    ) {
        String cleanActor = requireBounded(actorId, MAX_ACTOR_LEN, "actorId");
        String cleanOp = requireBounded(operationCode, MAX_OP_LEN, "operationCode");
        String cleanKey = requireBounded(idempotencyKey, MAX_KEY_LEN, "idempotencyKey");
        String cleanOutcome = requireBounded(responseOutcome, 40, "responseOutcome");
        String safeBody = (responseBodyJson == null || responseBodyJson.isBlank()) ? "{}" : responseBodyJson;
        return repository.completeOperation(cleanActor, cleanOp, cleanKey, cleanOutcome, safeBody);
    }

    public void releaseFailedInProgressOp(String actorId, String operationCode, String idempotencyKey) {
        String cleanActor = requireBounded(actorId, MAX_ACTOR_LEN, "actorId");
        String cleanOp = requireBounded(operationCode, MAX_OP_LEN, "operationCode");
        String cleanKey = requireBounded(idempotencyKey, MAX_KEY_LEN, "idempotencyKey");
        repository.deleteInProgress(cleanActor, cleanOp, cleanKey);
    }

    public int purgeExpired(Instant cutoff) {
        Instant effectiveCutoff = cutoff != null ? cutoff : clock.instant();
        return repository.purgeExpired(effectiveCutoff);
    }

    private static String requireBounded(String value, int maxLen, String field) {
        if (value == null || value.isBlank()) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, field + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                field + " exceeds maximum length of " + maxLen
            );
        }
        return trimmed;
    }
}
