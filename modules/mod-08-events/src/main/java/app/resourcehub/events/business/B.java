package app.resourcehub.events.business;

import app.resourcehub.access.business.structs.IdentityStatus;
import app.resourcehub.access.business.structs.UserManagement;
import app.resourcehub.events.business.logic.instance.IdempotencyBusiness;
import app.resourcehub.events.business.logic.instance.NotificationDispatchBusiness;
import app.resourcehub.events.business.logic.instance.OutboxPublisherBusiness;
import app.resourcehub.events.business.structs.EventBusPort;
import app.resourcehub.events.business.structs.NotificationChannelPort;
import app.resourcehub.events.business.structs.RecipientContact;
import app.resourcehub.events.business.structs.RecipientContactResolverPort;
import app.resourcehub.events.repository.R;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

public final class B {

    private static IdempotencyBusiness idempotencyBusiness;
    private static OutboxPublisherBusiness outboxPublisherBusiness;
    private static NotificationDispatchBusiness notificationDispatchBusiness;

    private B() {
        throw new UnsupportedOperationException("Static XF business injector");
    }

    public static void init() {
        init(Clock.systemUTC(), null, defaultAccessContactResolver(), payload -> {
        });
    }

    public static void init(
        Clock clock,
        EventBusPort eventBusPort,
        RecipientContactResolverPort contactResolver,
        NotificationChannelPort channelPort
    ) {
        init(clock, eventBusPort, contactResolver, channelPort, 5, Duration.ofSeconds(10), 3);
    }

    public static void init(
        Clock clock,
        EventBusPort eventBusPort,
        RecipientContactResolverPort contactResolver,
        NotificationChannelPort channelPort,
        int outboxMaxRetries,
        Duration outboxBackoff,
        int notificationMaxRetries
    ) {
        Clock effectiveClock = clock != null ? clock : Clock.systemUTC();
        idempotencyBusiness = new IdempotencyBusiness(R.idempotency(), effectiveClock);
        outboxPublisherBusiness = new OutboxPublisherBusiness(
            R.outbox(),
            eventBusPort,
            effectiveClock,
            outboxMaxRetries,
            outboxBackoff
        );
        RecipientContactResolverPort effectiveResolver =
            contactResolver != null ? contactResolver : defaultAccessContactResolver();
        notificationDispatchBusiness = new NotificationDispatchBusiness(
            R.notifications(),
            effectiveResolver,
            channelPort,
            effectiveClock,
            notificationMaxRetries
        );
    }

    public static boolean isInitialized() {
        return outboxPublisherBusiness != null;
    }

    public static void terminate() {
        idempotencyBusiness = null;
        outboxPublisherBusiness = null;
        notificationDispatchBusiness = null;
    }

    public static IdempotencyBusiness idempotency() {
        if (idempotencyBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return idempotencyBusiness;
    }

    public static OutboxPublisherBusiness outbox() {
        if (outboxPublisherBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return outboxPublisherBusiness;
    }

    public static NotificationDispatchBusiness notifications() {
        if (notificationDispatchBusiness == null) {
            throw new IllegalStateException("B.init() has not been called");
        }
        return notificationDispatchBusiness;
    }

    private static RecipientContactResolverPort defaultAccessContactResolver() {
        return userId -> resolveFromMod02(userId);
    }

    private static Optional<RecipientContact> resolveFromMod02(UUID userId) {
        try {
            UserManagement user = app.resourcehub.access.business.B.users().getUserManagement(userId);
            if (user.status() == IdentityStatus.DELETED_GDPR || user.email() == null || user.email().isBlank()) {
                return Optional.empty();
            }
            return Optional.of(new RecipientContact(user.id(), user.email(), user.fullName()));
        } catch (IllegalStateException ex) {
            return Optional.empty();
        }
    }
}
