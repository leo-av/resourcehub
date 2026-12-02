package app.resourcehub.events.repository.structs;

public class EventsRepositoryException extends RuntimeException {

    private final String sqlState;

    public EventsRepositoryException(String message) {
        super(message);
        this.sqlState = null;
    }

    public EventsRepositoryException(String message, Throwable cause, String sqlState) {
        super(message, cause);
        this.sqlState = sqlState;
    }

    public String getSqlState() {
        return sqlState;
    }
}
