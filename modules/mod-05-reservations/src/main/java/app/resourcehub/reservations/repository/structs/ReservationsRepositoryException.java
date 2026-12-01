package app.resourcehub.reservations.repository.structs;

public class ReservationsRepositoryException extends RuntimeException {

    private final String sqlState;
    private final Integer conflictLineIndex;

    public ReservationsRepositoryException(String message, Throwable cause, String sqlState) {
        this(message, cause, sqlState, null);
    }

    public ReservationsRepositoryException(
        String message,
        Throwable cause,
        String sqlState,
        Integer conflictLineIndex
    ) {
        super(message, cause);
        this.sqlState = sqlState;
        this.conflictLineIndex = conflictLineIndex;
    }

    public ReservationsRepositoryException(String message) {
        this(message, null, null, null);
    }

    public String getSqlState() {
        return sqlState;
    }

    public Integer getConflictLineIndex() {
        return conflictLineIndex;
    }
}
