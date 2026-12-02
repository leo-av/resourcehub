package app.resourcehub.events.business.structs;

import java.time.Instant;
import java.util.UUID;

public record NotificationDispatch(
    UUID id,
    UUID sourceEventId,
    UUID recipientUserId,
    String notificationType,
    NotificationChannelCode channelCode,
    NotificationDispatchStatus status,
    int retryCount,
    Instant createdAt,
    Instant sentAt
) {
}
