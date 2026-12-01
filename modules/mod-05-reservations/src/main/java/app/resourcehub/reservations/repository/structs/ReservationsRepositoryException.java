package app.resourcehub.reservations.repository.structs;

public class ReservationsRepositoryException extends RuntimeException {

    private final String sqlState;
    private final Integer conflictLineIndex;
    private final boolean capacityExceeded;

    public ReservationsRepositoryException(String message, Throwable cause, String sqlState) {
        this(message, cause, sqlState, null, false);
    }

    public ReservationsRepositoryException(
        String message,
        Throwable cause,
        String sqlState,
        Integer conflictLineIndex
    ) {
        this(message, cause, sqlState, conflictLineIndex, false);
    }

    public ReservationsRepositoryException(
        String message,
        Throwable cause,
        String sqlState,
        Integer conflictLineIndex,
        boolean capacityExceeded
    ) {
        super(message, cause);
        this.sqlState = sqlState;
        this.conflictLineIndex = conflictLineIndex;
        this.capacityExceeded = capacityExceeded;
    }

    public ReservationsRepositoryException(String message) {
        this(message, null, null, null, false);
    }

    public String getSqlState() {
        return sqlState;
    }

    public Integer getConflictLineIndex() {
        return conflictLineIndex;
    }

    public boolean isCapacityExceeded() {
        return capacityExceeded;
    }
}
