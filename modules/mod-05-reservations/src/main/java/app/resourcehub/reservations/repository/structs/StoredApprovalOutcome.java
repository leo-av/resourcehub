package app.resourcehub.reservations.repository.structs;

public record StoredApprovalOutcome(
    boolean found,
    boolean expiredInline,
    boolean statusMismatch,
    StoredReservationAggregate aggregate,
    StoredApprovalDecision decision
) {
}
