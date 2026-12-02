package app.resourcehub.events.business.structs;

public enum OutboxPublishStatus {
    PENDING,
    PUBLISHED,
    DEAD_LETTER
}
