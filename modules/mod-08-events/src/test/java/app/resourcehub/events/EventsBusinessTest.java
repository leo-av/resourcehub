package app.resourcehub.events;

import app.resourcehub.events.api.A;
import app.resourcehub.events.business.logic.instance.IdempotencyBusiness;
import app.resourcehub.events.business.logic.instance.NotificationDispatchBusiness;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.business.structs.DispatchNotificationCommand;
import app.resourcehub.events.business.structs.DomainEventEnvelope;
import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.IdempotencyDecision;
import app.resourcehub.events.business.structs.IdempotencyStatus;
import app.resourcehub.events.business.structs.NotificationChannelCode;
import app.resourcehub.events.business.structs.NotificationDispatch;
import app.resourcehub.events.business.structs.NotificationDispatchStatus;
import app.resourcehub.events.business.structs.OutboxPublishStatus;
import app.resourcehub.events.business.structs.OutboxRelayReport;
import app.resourcehub.events.business.structs.PublishDomainEventCommand;
import app.resourcehub.events.business.structs.RecipientContact;
import app.resourcehub.events.business.structs.TransientNotificationPayload;
import app.resourcehub.events.business.utils.PayloadHashUtils;
import app.resourcehub.events.repository.logic.local.IdempotencyRepository;
import app.resourcehub.events.repository.logic.local.NotificationDeliveryRepository;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import app.resourcehub.events.repository.structs.StoredIdempotentOperation;
import app.resourcehub.events.repository.structs.StoredNotificationDispatch;
import app.resourcehub.events.repository.structs.StoredOutboxEvent;
import app.resourcehub.shared.api.structs.ResponseWrapper;
import app.resourcehub.shared.business.structs.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("TT-052, TT-053 & TT-054 [PRU-01] — Idempotencia SHA-256, Transactional Outbox y Notificaciones 0-PII")
class EventsBusinessTest {

    private static final Instant T0 = Instant.parse("2026-12-02T10:00:00Z");

    private MutableClock clock;
    private InMemoryIdempotencyRepo idempotencyRepo;
    private InMemoryOutboxRepo outboxRepo;
    private InMemoryNotificationRepo notificationRepo;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        idempotencyRepo = new InMemoryIdempotencyRepo();
        outboxRepo = new InMemoryOutboxRepo();
        notificationRepo = new InMemoryNotificationRepo();
    }

    @AfterEach
    void tearDown() {
        XF.terminate();
    }

    @Test
    @DisplayName("TT-052 [ESC-EVT2-01..04]: IdempotencyBusiness gestiona STARTED, REPLAYED, 400801 (IN_PROGRESS), 500801 (DM-04) y TTL")
    void shouldEnforceIdempotencyLifecycleConflictAndExpiration() {
        IdempotencyBusiness biz = new IdempotencyBusiness(idempotencyRepo, clock);

        String actorId = "user-123";
        String opCode = "RESERVATION_CREATE";
        String key = "idem-abc-001";
        String payloadA = "{\"resourceId\":\"r1\",\"units\":2}";
        String payloadB = "{\"resourceId\":\"r1\",\"units\":5}";

        IdempotencyDecision first = biz.checkOrStartIdempotentOp(actorId, opCode, key, payloadA, Duration.ofHours(24));
        assertThat(first.status()).isEqualTo(IdempotencyStatus.STARTED);
        assertThat(first.replayed()).isFalse();
        assertThat(first.payloadHash()).hasSize(64).isEqualTo(PayloadHashUtils.sha256Hex(payloadA));

        assertThatThrownBy(() -> biz.checkOrStartIdempotentOp(actorId, opCode, key, payloadA, Duration.ofHours(24)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EVENTS_IDEMPOTENCY_IN_PROGRESS));

        StoredIdempotentOperation completed = biz.completeIdempotentOp(
            actorId,
            opCode,
            key,
            "ACCEPTED",
            "{\"reservationId\":\"res-99\"}"
        );
        assertThat(completed.responseOutcome()).isEqualTo("ACCEPTED");

        IdempotencyDecision replay = biz.checkOrStartIdempotentOp(actorId, opCode, key, payloadA, Duration.ofHours(24));
        assertThat(replay.status()).isEqualTo(IdempotencyStatus.REPLAYED);
        assertThat(replay.replayed()).isTrue();
        assertThat(replay.responseBodyJson()).isEqualTo("{\"reservationId\":\"res-99\"}");

        assertThatThrownBy(() -> biz.checkOrStartIdempotentOp(actorId, opCode, key, payloadB, Duration.ofHours(24)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.EVENTS_IDEMPOTENCY_CONFLICT));

        clock.setInstant(T0.plus(Duration.ofHours(25)));
        IdempotencyDecision renewed = biz.checkOrStartIdempotentOp(actorId, opCode, key, payloadB, Duration.ofHours(1));
        assertThat(renewed.status()).isEqualTo(IdempotencyStatus.STARTED);

        biz.releaseFailedInProgressOp(actorId, opCode, key);
        assertThat(idempotencyRepo.findByActorOpAndKey(actorId, opCode, key)).isEmpty();
        assertThat(biz.purgeExpired(clock.instant().plusSeconds(10))).isZero();
    }

    @Test
    @DisplayName("TT-052: Valida parámetros sintácticos con VALIDATION_FAILED")
    void shouldRejectInvalidIdempotencyInputs() {
        IdempotencyBusiness biz = new IdempotencyBusiness(idempotencyRepo, clock);

        assertThatThrownBy(() -> biz.checkOrStartIdempotentOp(" ", "OP", "k1", "{}", Duration.ofMinutes(5)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED));

        assertThatThrownBy(() -> biz.checkOrStartIdempotentOp("a1", "OP", "", "{}", Duration.ofMinutes(5)))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED));

        assertThatThrownBy(() -> biz.checkOrStartIdempotentOp("a1", "OP", "k1", "{}", Duration.ZERO))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED));
    }

    @Test
    @DisplayName("TT-053 [ESC-EVT3-02..04]: OutboxPublisherBusiness publica eventos sin PII, aplica backoff exponencial y DEAD_LETTER")
    void shouldPublishOutboxGuardPiiAndApplyExponentialBackoffToDeadLetter() {
        UUID orgId = UUID.randomUUID();
        UUID resId = UUID.randomUUID();

        AtomicInteger attempts = new AtomicInteger();
        List<DomainEventEnvelope> delivered = new ArrayList<>();
        OutboxPublisherBusiness publisher = new OutboxPublisherBusiness(
            outboxRepo,
            envelope -> {
                if (attempts.incrementAndGet() <= 2) {
                    throw new IllegalStateException("Transient broker failure");
                }
                delivered.add(envelope);
            },
            clock,
            3,
            Duration.ofSeconds(10)
        );

        assertThatThrownBy(() -> publisher.publishInCurrentTx(new PublishDomainEventCommand(
            orgId,
            "RESERVATION",
            resId,
            "RESERVATION_CREATED",
            1,
            "{\"email\":\"leaked@test.es\"}",
            "corr-pii"
        )))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED));

        assertThatThrownBy(() -> publisher.publishInCurrentTx(new PublishDomainEventCommand(
            orgId,
            "RESERVATION",
            resId,
            "RESERVATION_CREATED",
            0,
            "{}",
            "corr-bad-ver"
        )))
            .isInstanceOf(EventsBusinessException.class)
            .satisfies(ex -> assertThat(((EventsBusinessException) ex).getErrorCode())
                .isEqualTo(ErrorCode.VALIDATION_FAILED));

        DomainEventEnvelope env = publisher.publishInCurrentTx(new PublishDomainEventCommand(
            orgId,
            "RESERVATION",
            resId,
            "RESERVATION_CONFIRMED",
            1,
            "{\"reservationId\":\"" + resId + "\"}",
            "corr-1"
        ));
        assertThat(env.publishStatus()).isEqualTo(OutboxPublishStatus.PENDING);

        OutboxRelayReport r1 = publisher.relayPendingBatch(10);
        assertThat(r1.claimedCount()).isEqualTo(1);
        assertThat(r1.retriedCount()).isEqualTo(1);
        assertThat(outboxRepo.findById(env.id()).orElseThrow().nextAttemptAt()).isEqualTo(T0.plusSeconds(10));

        clock.setInstant(T0.plusSeconds(10));
        OutboxRelayReport r2 = publisher.relayPendingBatch(10);
        assertThat(r2.retriedCount()).isEqualTo(1);
        assertThat(outboxRepo.findById(env.id()).orElseThrow().nextAttemptAt()).isEqualTo(T0.plusSeconds(30));

        clock.setInstant(T0.plusSeconds(30));
        OutboxRelayReport r3 = publisher.relayPendingBatch(10);
        assertThat(r3.publishedCount()).isEqualTo(1);
        assertThat(delivered).hasSize(1);
        assertThat(outboxRepo.findById(env.id()).orElseThrow().publishStatus()).isEqualTo("PUBLISHED");

        DomainEventEnvelope failing = publisher.publishInCurrentTx(new PublishDomainEventCommand(
            orgId,
            "RESERVATION",
            resId,
            "RESERVATION_CANCELLED",
            1,
            "{\"reservationId\":\"" + resId + "\"}",
            "corr-2"
        ));
        OutboxPublisherBusiness alwaysFail = new OutboxPublisherBusiness(
            outboxRepo,
            e -> {
                throw new IllegalStateException("Permanent consumer error");
            },
            clock,
            2,
            Duration.ofSeconds(5)
        );
        assertThat(alwaysFail.relayPendingBatch(10).retriedCount()).isEqualTo(1);
        clock.setInstant(clock.instant().plusSeconds(10));
        OutboxRelayReport dlqReport = alwaysFail.relayPendingBatch(10);
        assertThat(dlqReport.deadLetteredCount()).isEqualTo(1);
        assertThat(outboxRepo.findById(failing.id()).orElseThrow().publishStatus()).isEqualTo("DEAD_LETTER");
    }

    @Test
    @DisplayName("TT-054 [ESC-EVT1-01..04]: NotificationDispatchBusiness resuelve PII en memoria, "
        + "deduplica y respeta RGPD")
    void shouldDispatchNotificationsWithEphemeralContactResolutionAndDeduplication() {
        UUID sourceEventId = UUID.randomUUID();
        UUID activeUserId = UUID.randomUUID();
        UUID gdprUserId = UUID.randomUUID();

        AtomicReference<TransientNotificationPayload> capturedPayload = new AtomicReference<>();
        AtomicInteger channelCalls = new AtomicInteger();

        NotificationDispatchBusiness biz = new NotificationDispatchBusiness(
            notificationRepo,
            userId -> activeUserId.equals(userId)
                ? Optional.of(new RecipientContact(activeUserId, "cliente@alfa.es", "Cliente Alfa"))
                : Optional.empty(),
            payload -> {
                channelCalls.incrementAndGet();
                capturedPayload.set(payload);
            },
            clock,
            2
        );

        NotificationDispatch first = biz.dispatchNotification(new DispatchNotificationCommand(
            sourceEventId,
            activeUserId,
            "FORCED_BLOCK_CANCELLATION",
            NotificationChannelCode.TRANSACTIONAL_MAIL,
            "corr-notif-1",
            "Tu reserva fue cancelada por bloqueo de emergencia."
        ));
        assertThat(first.status()).isEqualTo(NotificationDispatchStatus.SENT);
        assertThat(first.sentAt()).isEqualTo(T0);
        assertThat(channelCalls.get()).isEqualTo(1);
        assertThat(capturedPayload.get().deliveryAddress()).isEqualTo("cliente@alfa.es");

        NotificationDispatch duplicate = biz.dispatchNotification(new DispatchNotificationCommand(
            sourceEventId,
            activeUserId,
            "FORCED_BLOCK_CANCELLATION",
            NotificationChannelCode.TRANSACTIONAL_MAIL,
            "corr-notif-1",
            "Tu reserva fue cancelada por bloqueo de emergencia."
        ));
        assertThat(duplicate.id()).isEqualTo(first.id());
        assertThat(channelCalls.get()).isEqualTo(1);

        NotificationDispatch gdprResult = biz.dispatchNotification(new DispatchNotificationCommand(
            sourceEventId,
            gdprUserId,
            "FORCED_BLOCK_CANCELLATION",
            NotificationChannelCode.TRANSACTIONAL_MAIL,
            "corr-notif-2",
            "Aviso"
        ));
        assertThat(gdprResult.status()).isEqualTo(NotificationDispatchStatus.FAILED_PERMANENT);
        assertThat(channelCalls.get()).isEqualTo(1);

        UUID inAppUser = UUID.randomUUID();
        NotificationDispatchBusiness failingChannelBiz = new NotificationDispatchBusiness(
            notificationRepo,
            id -> Optional.empty(),
            payload -> {
                throw new IllegalStateException("Channel timeout");
            },
            clock,
            2
        );
        NotificationDispatch retry1 = failingChannelBiz.dispatchNotification(new DispatchNotificationCommand(
            sourceEventId,
            inAppUser,
            "RESERVATION_REMINDER",
            NotificationChannelCode.IN_APP,
            "corr-notif-3",
            "Recordatorio"
        ));
        assertThat(retry1.status()).isEqualTo(NotificationDispatchStatus.PENDING);
        assertThat(retry1.retryCount()).isEqualTo(1);

        NotificationDispatch retry2 = failingChannelBiz.dispatchNotification(new DispatchNotificationCommand(
            sourceEventId,
            inAppUser,
            "RESERVATION_REMINDER",
            NotificationChannelCode.IN_APP,
            "corr-notif-3",
            "Recordatorio"
        ));
        assertThat(retry2.status()).isEqualTo(NotificationDispatchStatus.FAILED_PERMANENT);
        assertThat(retry2.retryCount()).isEqualTo(2);
    }

    @Test
    @DisplayName("TT-053: XF init/A.outboxRelay envuelve OutboxRelayReport en ResponseWrapper OK")
    void shouldExposeOutboxRelayServiceThroughXfFacades() {
        XF.init();
        ResponseWrapper<OutboxRelayReport> wrapped = A.outboxRelay().relayPendingBatch(25, "req-xf-check");
        assertThat(wrapped.getCode()).isZero();
        assertThat(wrapped.getRequestId()).isEqualTo("req-xf-check");
    }

    private static final class MutableClock extends Clock {
        private Instant current;

        private MutableClock(Instant initial) {
            this.current = initial;
        }

        void setInstant(Instant next) {
            this.current = next;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current;
        }
    }

    private static final class InMemoryIdempotencyRepo extends IdempotencyRepository {
        private final Map<String, StoredIdempotentOperation> store = new LinkedHashMap<>();

        private static String keyOf(String actorId, String operationCode, String idempotencyKey) {
            return actorId + "|" + operationCode + "|" + idempotencyKey;
        }

        @Override
        public boolean tryInsertInProgress(StoredIdempotentOperation operation) {
            String key = keyOf(operation.actorId(), operation.operationCode(), operation.idempotencyKey());
            if (store.containsKey(key)) {
                return false;
            }
            store.put(key, operation);
            return true;
        }

        @Override
        public Optional<StoredIdempotentOperation> findByActorOpAndKey(
            String actorId,
            String operationCode,
            String idempotencyKey
        ) {
            return Optional.ofNullable(store.get(keyOf(actorId, operationCode, idempotencyKey)));
        }

        @Override
        public boolean replaceExpiredInProgress(StoredIdempotentOperation operation, Instant now) {
            String key = keyOf(operation.actorId(), operation.operationCode(), operation.idempotencyKey());
            StoredIdempotentOperation cur = store.get(key);
            if (cur == null || cur.expiresAt().isAfter(now)) {
                return false;
            }
            store.put(key, operation);
            return true;
        }

        @Override
        public StoredIdempotentOperation completeOperation(
            String actorId,
            String operationCode,
            String idempotencyKey,
            String responseOutcome,
            String responseBodyJson
        ) {
            String key = keyOf(actorId, operationCode, idempotencyKey);
            StoredIdempotentOperation cur = store.get(key);
            StoredIdempotentOperation updated = new StoredIdempotentOperation(
                cur.id(), cur.actorId(), cur.operationCode(), cur.idempotencyKey(),
                cur.payloadHash(), responseOutcome, responseBodyJson, cur.createdAt(), cur.expiresAt()
            );
            store.put(key, updated);
            return updated;
        }

        @Override
        public void deleteInProgress(String actorId, String operationCode, String idempotencyKey) {
            String key = keyOf(actorId, operationCode, idempotencyKey);
            StoredIdempotentOperation cur = store.get(key);
            if (cur != null && "IN_PROGRESS".equals(cur.responseOutcome())) {
                store.remove(key);
            }
        }

        @Override
        public int purgeExpired(Instant cutoff) {
            int before = store.size();
            store.entrySet().removeIf(e -> !e.getValue().expiresAt().isAfter(cutoff));
            return before - store.size();
        }
    }

    private static final class InMemoryOutboxRepo extends OutboxEventRepository {
        private final Map<UUID, StoredOutboxEvent> store = new LinkedHashMap<>();

        @Override
        public StoredOutboxEvent insert(StoredOutboxEvent event) {
            store.put(event.id(), event);
            return event;
        }

        @Override
        public Optional<StoredOutboxEvent> findById(UUID eventId) {
            return Optional.ofNullable(store.get(eventId));
        }

        @Override
        public List<StoredOutboxEvent> claimPendingBatch(int batchSize, Instant now) {
            return store.values().stream()
                .filter(e -> "PENDING".equals(e.publishStatus()) && !e.nextAttemptAt().isAfter(now))
                .limit(batchSize)
                .toList();
        }

        @Override
        public StoredOutboxEvent markPublished(UUID eventId, Instant publishedAt) {
            StoredOutboxEvent cur = store.get(eventId);
            StoredOutboxEvent updated = new StoredOutboxEvent(
                cur.id(), cur.organizationId(), cur.aggregateType(), cur.aggregateId(),
                cur.eventType(), cur.schemaVersion(), cur.payloadJson(), cur.correlationId(),
                "PUBLISHED", cur.retryCount(), cur.nextAttemptAt(), cur.occurredAt(), publishedAt
            );
            store.put(eventId, updated);
            return updated;
        }

        @Override
        public StoredOutboxEvent markRetryOrDeadLetter(
            UUID eventId,
            int nextRetryCount,
            Instant nextAttemptAt,
            String targetStatus
        ) {
            StoredOutboxEvent cur = store.get(eventId);
            StoredOutboxEvent updated = new StoredOutboxEvent(
                cur.id(), cur.organizationId(), cur.aggregateType(), cur.aggregateId(),
                cur.eventType(), cur.schemaVersion(), cur.payloadJson(), cur.correlationId(),
                targetStatus, nextRetryCount, nextAttemptAt, cur.occurredAt(), null
            );
            store.put(eventId, updated);
            return updated;
        }
    }

    private static final class InMemoryNotificationRepo extends NotificationDeliveryRepository {
        private final Map<UUID, StoredNotificationDispatch> byId = new LinkedHashMap<>();
        private final Map<String, UUID> uniqueKey = new LinkedHashMap<>();

        private static String uqKey(UUID eventId, UUID recipientId, String channel) {
            return eventId + "|" + recipientId + "|" + channel;
        }

        @Override
        public StoredNotificationDispatch insertOrLoadExisting(StoredNotificationDispatch dispatch) {
            String key = uqKey(dispatch.sourceEventId(), dispatch.recipientUserId(), dispatch.channelCode());
            UUID existingId = uniqueKey.get(key);
            if (existingId != null) {
                return byId.get(existingId);
            }
            uniqueKey.put(key, dispatch.id());
            byId.put(dispatch.id(), dispatch);
            return dispatch;
        }

        @Override
        public Optional<StoredNotificationDispatch> findById(UUID dispatchId) {
            return Optional.ofNullable(byId.get(dispatchId));
        }

        @Override
        public StoredNotificationDispatch markSent(UUID dispatchId, Instant sentAt) {
            StoredNotificationDispatch cur = byId.get(dispatchId);
            StoredNotificationDispatch updated = new StoredNotificationDispatch(
                cur.id(), cur.sourceEventId(), cur.recipientUserId(), cur.notificationType(),
                cur.channelCode(), "SENT", cur.retryCount(), cur.createdAt(), sentAt
            );
            byId.put(dispatchId, updated);
            return updated;
        }

        @Override
        public StoredNotificationDispatch markRetryOrFailedPermanent(
            UUID dispatchId,
            int nextRetryCount,
            String targetStatus
        ) {
            StoredNotificationDispatch cur = byId.get(dispatchId);
            StoredNotificationDispatch updated = new StoredNotificationDispatch(
                cur.id(), cur.sourceEventId(), cur.recipientUserId(), cur.notificationType(),
                cur.channelCode(), targetStatus, nextRetryCount, cur.createdAt(), null
            );
            byId.put(dispatchId, updated);
            return updated;
        }
    }
}
