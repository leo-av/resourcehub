package app.resourcehub.events.business.structs;

@FunctionalInterface
public interface NotificationChannelPort {
    void send(TransientNotificationPayload payload);
}
