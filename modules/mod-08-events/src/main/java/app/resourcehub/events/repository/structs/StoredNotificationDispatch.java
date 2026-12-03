package app.resourcehub.events.repository.structs;

import java.time.Instant;
import java.util.UUID;

public record StoredNotificationDispatch(
    UUID id,
    UUID sourceEventId,
    UUID recipientUserId,
    String notificationType,
    String channelCode,
    String status,
    int retryCount,
    Instant createdAt,
    Instant sentAt
) {
}
