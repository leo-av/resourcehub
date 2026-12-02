package app.resourcehub.reservations.business.structs;

import java.time.Instant;

public record PreviewTemporalBlockCommand(
    Instant startAt,
    Instant endAt
) {
}
