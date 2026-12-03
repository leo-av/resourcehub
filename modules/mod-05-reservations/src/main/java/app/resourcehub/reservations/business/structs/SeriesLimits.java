package app.resourcehub.reservations.business.structs;

public record SeriesLimits(
    int maxHorizonDays,
    int maxOccurrences
) {

    public static final int DEFAULT_MAX_HORIZON_DAYS = 365;
    public static final int DEFAULT_MAX_OCCURRENCES = 52;
    public static final SeriesLimits DEFAULT = new SeriesLimits(
        DEFAULT_MAX_HORIZON_DAYS,
        DEFAULT_MAX_OCCURRENCES
    );

    public SeriesLimits {
        if (maxHorizonDays < 1 || maxOccurrences < 1) {
            throw new IllegalArgumentException("Series limits must be positive");
        }
    }
}
