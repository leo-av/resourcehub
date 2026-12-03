package app.resourcehub.reservations.business.structs;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

public record RecurringSeries(
    UUID id,
    UUID requesterId,
    UUID holderId,
    SeriesFrequency frequency,
    String daysOfWeekMask,
    SeriesConflictPolicy conflictPolicy,
    LocalTime localStartTime,
    int durationMinutes,
    LocalDate seriesStartDate,
    LocalDate seriesEndDate,
    int requestedOccurrences,
    int createdOccurrences,
    int skippedOccurrences,
    Instant createdAt
) {
}
