package app.resourcehub.events.business.logic.instance;

import app.resourcehub.events.business.structs.DispatchNotificationCommand;
import app.resourcehub.events.business.structs.EventsBusinessException;
import app.resourcehub.events.business.structs.NotificationChannelCode;
import app.resourcehub.events.business.structs.NotificationChannelPort;
import app.resourcehub.events.business.structs.NotificationDispatch;
import app.resourcehub.events.business.structs.NotificationDispatchStatus;
import app.resourcehub.events.business.structs.RecipientContact;
import app.resourcehub.events.business.structs.RecipientContactResolverPort;
import app.resourcehub.events.business.structs.TransientNotificationPayload;
import app.resourcehub.events.repository.logic.local.NotificationDeliveryRepository;
import app.resourcehub.events.repository.structs.StoredNotificationDispatch;
import app.resourcehub.shared.business.structs.ErrorCode;
import app.resourcehub.shared.business.utils.UuidV7Utils;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

public class NotificationDispatchBusiness {

    private static final int MAX_TYPE_LEN = 60;

    private final NotificationDeliveryRepository repository;
    private final RecipientContactResolverPort contactResolver;
    private final NotificationChannelPort channelPort;
    private final Clock clock;
    private final int maxRetries;

    public NotificationDispatchBusiness(
        NotificationDeliveryRepository repository,
        RecipientContactResolverPort contactResolver,
        NotificationChannelPort channelPort,
        Clock clock
    ) {
        this(repository, contactResolver, channelPort, clock, 3);
    }

    public NotificationDispatchBusiness(
        NotificationDeliveryRepository repository,
        RecipientContactResolverPort contactResolver,
        NotificationChannelPort channelPort,
        Clock clock,
        int maxRetries
    ) {
        if (repository == null) {
            throw new IllegalArgumentException("repository must not be null");
        }
        this.repository = repository;
        this.contactResolver = contactResolver != null ? contactResolver : id -> Optional.empty();
        this.channelPort = channelPort != null ? channelPort : payload -> {
        };
        this.clock = clock != null ? clock : Clock.systemUTC();
        this.maxRetries = maxRetries > 0 ? maxRetries : 3;
    }

    public NotificationDispatch dispatchNotification(DispatchNotificationCommand command) {
        if (command == null || command.sourceEventId() == null || command.recipientUserId() == null) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "sourceEventId and recipientUserId must not be null"
            );
        }
        if (command.channelCode() == null) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "channelCode is mandatory");
        }
        if (command.notificationType() == null || command.notificationType().isBlank()
            || command.notificationType().trim().length() > MAX_TYPE_LEN) {
            throw new EventsBusinessException(
                ErrorCode.VALIDATION_FAILED,
                "notificationType must be 1..60 characters"
            );
        }

        Instant now = clock.instant();
        StoredNotificationDispatch current = repository.insertOrLoadExisting(new StoredNotificationDispatch(
            UuidV7Utils.generate(),
            command.sourceEventId(),
            command.recipientUserId(),
            command.notificationType().trim(),
            command.channelCode().dbCode(),
            NotificationDispatchStatus.PENDING.name(),
            0,
            now,
            null
        ));

        NotificationDispatchStatus existingStatus = NotificationDispatchStatus.valueOf(current.status());
        if (existingStatus == NotificationDispatchStatus.SENT
            || existingStatus == NotificationDispatchStatus.FAILED_PERMANENT) {
            return mapToDomain(current);
        }

        String deliveryAddress = null;
        String displayLabel = null;
        if (command.channelCode() == NotificationChannelCode.TRANSACTIONAL_MAIL) {
            Optional<RecipientContact> resolved = contactResolver.resolve(command.recipientUserId());
            if (resolved.isEmpty()
                || resolved.get().deliveryAddress() == null
                || resolved.get().deliveryAddress().isBlank()) {
                StoredNotificationDispatch permanent = repository.markRetryOrFailedPermanent(
                    current.id(),
                    current.retryCount(),
                    NotificationDispatchStatus.FAILED_PERMANENT.name()
                );
                return mapToDomain(permanent);
            }
            deliveryAddress = resolved.get().deliveryAddress();
            displayLabel = resolved.get().displayLabel();
        }

        TransientNotificationPayload payload = new TransientNotificationPayload(
            current.id(),
            current.sourceEventId(),
            deliveryAddress,
            displayLabel,
            current.notificationType(),
            command.channelCode(),
            command.correlationId() != null ? command.correlationId() : "",
            command.summaryText() != null ? command.summaryText() : ""
        );

        try {
            channelPort.send(payload);
            return mapToDomain(repository.markSent(current.id(), clock.instant()));
        } catch (RuntimeException ex) {
            int nextRetry = current.retryCount() + 1;
            NotificationDispatchStatus targetStatus = nextRetry >= maxRetries
                ? NotificationDispatchStatus.FAILED_PERMANENT
                : NotificationDispatchStatus.PENDING;
            return mapToDomain(repository.markRetryOrFailedPermanent(
                current.id(),
                nextRetry,
                targetStatus.name()
            ));
        }
    }

    public Optional<NotificationDispatch> findById(UUID dispatchId) {
        if (dispatchId == null) {
            throw new EventsBusinessException(ErrorCode.VALIDATION_FAILED, "dispatchId must not be null");
        }
        return repository.findById(dispatchId).map(NotificationDispatchBusiness::mapToDomain);
    }

    private static NotificationDispatch mapToDomain(StoredNotificationDispatch stored) {
        return new NotificationDispatch(
            stored.id(),
            stored.sourceEventId(),
            stored.recipientUserId(),
            stored.notificationType(),
            NotificationChannelCode.fromDbCode(stored.channelCode()),
            NotificationDispatchStatus.valueOf(stored.status()),
            stored.retryCount(),
            stored.createdAt(),
            stored.sentAt()
        );
    }
}
