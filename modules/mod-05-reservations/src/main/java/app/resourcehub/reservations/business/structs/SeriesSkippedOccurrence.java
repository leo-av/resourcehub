package app.resourcehub.reservations.business.structs;

import app.resourcehub.shared.business.structs.ErrorCode;
import java.time.LocalDate;

public record SeriesSkippedOccurrence(
    int occurrenceIndex,
    LocalDate localDate,
    ErrorCode reasonCode,
    String reasonDetail
) {
}
