package app.resourcehub.events.business.structs;

import java.util.UUID;

public record TransientNotificationPayload(
    UUID dispatchId,
    UUID sourceEventId,
    String deliveryAddress,
    String displayLabel,
    String notificationType,
    NotificationChannelCode channelCode,
    String correlationId,
    String summaryText
) {
}
