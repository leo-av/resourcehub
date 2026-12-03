package app.resourcehub.reservations.business.structs;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.Set;
import java.util.UUID;

public record CreateRecurringSeriesCommand(
    UUID resourceId,
    Integer requestedUnits,
    UUID requestedHolderId,
    SeriesFrequency frequency,
    Set<DayOfWeek> daysOfWeek,
    SeriesConflictPolicy conflictPolicy,
    LocalTime localStartTime,
    int durationMinutes,
    LocalDate seriesStartDate,
    LocalDate seriesEndDate,
    Integer occurrenceCount
) {

    public CreateRecurringSeriesCommand(
        UUID resourceId,
        SeriesFrequency frequency,
        Set<DayOfWeek> daysOfWeek,
        SeriesConflictPolicy conflictPolicy,
        LocalTime localStartTime,
        int durationMinutes,
        LocalDate seriesStartDate,
        LocalDate seriesEndDate
    ) {
        this(
            resourceId,
            1,
            null,
            frequency,
            daysOfWeek,
            conflictPolicy,
            localStartTime,
            durationMinutes,
            seriesStartDate,
            seriesEndDate,
            null
        );
    }

    public CreateRecurringSeriesCommand(
        UUID resourceId,
        SeriesFrequency frequency,
        Set<DayOfWeek> daysOfWeek,
        SeriesConflictPolicy conflictPolicy,
        LocalTime localStartTime,
        int durationMinutes,
        LocalDate seriesStartDate,
        int occurrenceCount
    ) {
        this(
            resourceId,
            1,
            null,
            frequency,
            daysOfWeek,
            conflictPolicy,
            localStartTime,
            durationMinutes,
            seriesStartDate,
            null,
            occurrenceCount
        );
    }

    public CreateRecurringSeriesCommand {
        daysOfWeek = daysOfWeek == null ? Set.of() : Set.copyOf(daysOfWeek);
    }
}
