package app.resourcehub.reservations.repository.structs;

import java.util.List;

public record StoredForcedBlockOutcome<T>(
    T block,
    boolean conflictDetected,
    List<StoredConflictingReservationLine> conflicts,
    List<StoredCancelledTransition> cancelledTransitions
) {
    public StoredForcedBlockOutcome {
        conflicts = conflicts == null ? List.of() : List.copyOf(conflicts);
        cancelledTransitions = cancelledTransitions == null ? List.of() : List.copyOf(cancelledTransitions);
    }
}
