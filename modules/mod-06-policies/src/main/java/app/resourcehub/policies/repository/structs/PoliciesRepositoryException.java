package app.resourcehub.policies.repository.structs;

public class PoliciesRepositoryException extends RuntimeException {

    private final String sqlState;

    public PoliciesRepositoryException(String message) {
        this(message, null, null);
    }

    public PoliciesRepositoryException(String message, Throwable cause, String sqlState) {
        super(message, cause);
        this.sqlState = sqlState;
    }

    public String getSqlState() {
        return sqlState;
    }
}
