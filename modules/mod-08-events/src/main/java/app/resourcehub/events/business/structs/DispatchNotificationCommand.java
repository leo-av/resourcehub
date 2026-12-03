package app.resourcehub.events.business.structs;

import java.util.UUID;

public record DispatchNotificationCommand(
    UUID sourceEventId,
    UUID recipientUserId,
    String notificationType,
    NotificationChannelCode channelCode,
    String correlationId,
    String summaryText
) {
}
