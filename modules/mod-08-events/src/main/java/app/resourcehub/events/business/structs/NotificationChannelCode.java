package app.resourcehub.events.business.structs;

public enum NotificationChannelCode {
    IN_APP("IN_APP"),
    TRANSACTIONAL_MAIL("EMAIL"),
    WEBHOOK("WEBHOOK");

    private final String dbCode;

    NotificationChannelCode(String dbCode) {
        this.dbCode = dbCode;
    }

    public String dbCode() {
        return dbCode;
    }

    public static NotificationChannelCode fromDbCode(String code) {
        for (NotificationChannelCode value : values()) {
            if (value.dbCode.equals(code)) {
                return value;
            }
        }
        throw new IllegalArgumentException("Unknown notification channel code: " + code);
    }
}
