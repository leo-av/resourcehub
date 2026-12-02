package app.resourcehub.events.repository;

import app.resourcehub.events.repository.logic.local.IdempotencyRepository;
import app.resourcehub.events.repository.logic.local.NotificationDeliveryRepository;
import app.resourcehub.events.repository.logic.local.OutboxEventRepository;
import javax.sql.DataSource;

public final class R {

    private static IdempotencyRepository idempotencyRepository;
    private static OutboxEventRepository outboxEventRepository;
    private static NotificationDeliveryRepository notificationDeliveryRepository;

    private R() {
        throw new UnsupportedOperationException("Static XF repository injector");
    }

    public static void init() {
        idempotencyRepository = new IdempotencyRepository();
        outboxEventRepository = new OutboxEventRepository();
        notificationDeliveryRepository = new NotificationDeliveryRepository();
    }

    public static void init(DataSource dataSource) {
        if (dataSource == null) {
            throw new IllegalArgumentException("dataSource must not be null");
        }
        idempotencyRepository = new IdempotencyRepository(dataSource);
        outboxEventRepository = new OutboxEventRepository(dataSource);
        notificationDeliveryRepository = new NotificationDeliveryRepository(dataSource);
    }

    public static void terminate() {
        idempotencyRepository = null;
        outboxEventRepository = null;
        notificationDeliveryRepository = null;
    }

    public static IdempotencyRepository idempotency() {
        if (idempotencyRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return idempotencyRepository;
    }

    public static OutboxEventRepository outbox() {
        if (outboxEventRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return outboxEventRepository;
    }

    public static NotificationDeliveryRepository notifications() {
        if (notificationDeliveryRepository == null) {
            throw new IllegalStateException("R.init() has not been called");
        }
        return notificationDeliveryRepository;
    }
}
