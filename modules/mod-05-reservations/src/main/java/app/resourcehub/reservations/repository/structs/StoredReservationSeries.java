package app.resourcehub.reservations.repository.structs;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.UUID;

public record StoredReservationSeries(
    UUID id,
    UUID requesterId,
    UUID holderId,
    String frequencyCode,
    String daysOfWeekMask,
    String conflictPolicy,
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
