package app.resourcehub.events.business.structs;

@FunctionalInterface
public interface EventBusPort {
    void publish(DomainEventEnvelope envelope);
}
