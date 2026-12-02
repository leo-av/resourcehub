package app.resourcehub.events.business.logic.instance;

import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.events.business.structs.EventBusPort;
import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.OutboxPublishStatus;
import app.resourcehub.events.business.structs.OutboxRelayReport;
import app.resourcehub.events.business.structs.PublishDomainEventCommand;
import app.resourcehub.events.business.utils.PayloadHashUtils;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

public class OutboxPublisherBusiness {

    private static final int MAX_AGG_TYPE = 40;
    private static final int MAX_EVENT_TYPE = 80;
    private static final int MAX_CORR_LEN = 64;

    private final OutboxEventRepository repository;
    private final EventBusPort eventBusPort;
    private final Clock clock;
    private final int maxRetries;
    private final Duration baseBackoff;

    public OutboxPublisherBusiness(OutboxEventRepository repository, EventBusPort eventBusPort, Clock clock) {
        this(repository, eventBusPort, clock, 5, Duration.ofSeconds(10));
    }

    public OutboxPublisherBusiness(
        OutboxEventRepository repository,
        EventBusPort eventBusPort,
        Clock clock,
        int maxRetries,
        Duration baseBackoff
    ) {
        if (repository == null) {
            throw new IllegalArgumentException("repository must not be null");
        }
        this.repository = repository;
        this.eventBusPort = eventBusPort != null ? eventBusPort : ev -> {
        };
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.maxRetries = maxRetries > 0 ? maxRetries : 5;
        this.baseBackoff = baseBackoff != null && !baseBackoff.isNegative() ? baseBackoff : Duration.ofSeconds(10);
    }

    public DomainEventEnvelope publishInCurrentTx(PublishDomainEventCommand command) {
        if (command == null || command.organizationId() == null || command.aggregateId() == null) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "command, organizationId and aggregateId are mandatory"
            );
        }
        String aggType = requireBounded(command.aggregateType(), MAX_AGG_TYPE, "aggregateType");
        String eventType = requireBounded(command.eventType(), MAX_EVENT_TYPE, "eventType");
        String corrId = requireBounded(command.correlationId(), MAX_CORR_LEN, "correlationId");
        if (command.schemaVersion() < 1) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "schemaVersion must be >= 1");
        }
        if (command.payloadJson() == null || command.payloadJson().isBlank()) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "payloadJson must not be blank");
        }
        if (PayloadHashUtils.containsProhibitedPiiKeys(command.payloadJson())) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "Outbox event payload must not contain PII fields (ADR-015)"
            );
        }

        Instant now = clock.instant();
        StoredOutboxEvent stored = repository.insert(new StoredOutboxEvent(
            UuidV7Utils.generate(),
            command.organizationId(),
            aggType,
            command.aggregateId(),
            eventType,
            command.schemaVersion(),
            command.payloadJson(),
            corrId,
            OutboxPublishStatus.PENDING.name(),
            0,
            now,
            now,
            null
        ));
        return toEnvelope(stored);
    }

    public OutboxRelayReport relayPendingBatch(int batchSize) {
        if (batchSize < 1) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "batchSize must be >= 1");
        }
        Instant now = clock.instant();
        List<StoredOutboxEvent> claimed = repository.claimPendingBatch(batchSize, now);
        int published = 0;
        int retried = 0;
        int deadLettered = 0;

        for (StoredOutboxEvent stored : claimed) {
            DomainEventEnvelope envelope = toEnvelope(stored);
            try {
                eventBusPort.publish(envelope);
                repository.markPublished(stored.id(), now);
                published++;
            } catch (RuntimeException ex) {
                int nextRetry = stored.retryCount() + 1;
                if (nextRetry >= maxRetries) {
                    repository.markRetryOrDeadLetter(
                        stored.id(),
                        nextRetry,
                        now,
                        OutboxPublishStatus.DEAD_LETTER.name()
                    );
                    deadLettered++;
                } else {
                    long multiplier = 1L << Math.min(30, stored.retryCount());
                    Instant nextAttempt = now.plus(baseBackoff.multipliedBy(multiplier));
                    repository.markRetryOrDeadLetter(
                        stored.id(),
                        nextRetry,
                        nextAttempt,
                        OutboxPublishStatus.PENDING.name()
                    );
                    retried++;
                }
            }
        }
        return new OutboxRelayReport(claimed.size(), published, retried, deadLettered);
    }

    private static DomainEventEnvelope toEnvelope(StoredOutboxEvent s) {
        return new DomainEventEnvelope(
            s.id(),
            s.organizationId(),
            s.aggregateType(),
            s.aggregateId(),
            s.eventType(),
            s.schemaVersion(),
            s.payloadJson(),
            s.correlationId(),
            OutboxPublishStatus.valueOf(s.publishStatus()),
            s.retryCount(),
            s.occurredAt()
        );
    }

    private static String requireBounded(String value, int maxLen, String field) {
        if (value == null || value.isBlank()) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, field + " must not be blank");
        }
        String trimmed = value.trim();
        if (trimmed.length() > maxLen) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                field + " exceeds max length " + maxLen
            );
        }
        return trimmed;
    }
}
