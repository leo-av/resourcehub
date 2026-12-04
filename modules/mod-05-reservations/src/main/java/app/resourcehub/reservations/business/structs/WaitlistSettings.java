package app.resourcehub.reservations.business.structs;

public record WaitlistSettings(
    int maxEntries,
    int offerWindowMinutes
) {

    public static final int DEFAULT_MAX_ENTRIES = 50;
    public static final int DEFAULT_OFFER_WINDOW_MINUTES = 15;
    public static final WaitlistSettings DEFAULT = new WaitlistSettings(
        DEFAULT_MAX_ENTRIES,
        DEFAULT_OFFER_WINDOW_MINUTES
    );

    public WaitlistSettings {
        if (maxEntries < 1 || offerWindowMinutes < 1) {
            throw new IllegalArgumentException("Waitlist settings must be positive");
        }
    }
}
