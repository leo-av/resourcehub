package app.resourcehub.policies.repository.base;

import app.resourcehub.policies.repository.structs.PoliciesRepositoryException;
import app.resourcehub.shared.repository.base.SharedTransactionContext;
import java.sql.Connection;
import java.sql.SQLException;
import javax.sql.DataSource;

public abstract class PostgresRepository {

    private final DataSource dataSource;

    protected PostgresRepository() {
        this.dataSource = null;
    }

    protected PostgresRepository(DataSource dataSource) {
        if (dataSource == null) {
            throw new IllegalArgumentException("dataSource must not be null");
        }
        this.dataSource = dataSource;
    }

    public boolean isConfigured() {
        return dataSource != null;
    }

    protected <T> T executeWithConnection(SqlWork<T> work, String operation) {
        Object resource = SharedTransactionContext.currentResource();
        if (resource instanceof Connection sharedConn) {
            try {
                return work.execute(sharedConn);
            } catch (SQLException ex) {
                throw new PoliciesRepositoryException(
                    "PostgreSQL failure during shared " + operation + ": " + ex.getMessage(),
                    ex,
                    ex.getSQLState()
                );
            }
        }
        if (dataSource == null) {
            throw new PoliciesRepositoryException("DataSource not configured for " + operation);
        }
        try (Connection connection = dataSource.getConnection()) {
            return work.execute(connection);
        } catch (SQLException ex) {
            throw new PoliciesRepositoryException(
                "PostgreSQL failure during " + operation + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    protected <T> T executeTransaction(SqlWork<T> work, String operation) {
        Object resource = SharedTransactionContext.currentResource();
        if (resource instanceof Connection sharedConn) {
            try {
                return work.execute(sharedConn);
            } catch (SQLException ex) {
                throw new PoliciesRepositoryException(
                    "PostgreSQL failure during shared tx " + operation + ": " + ex.getMessage(),
                    ex,
                    ex.getSQLState()
                );
            }
        }
        if (dataSource == null) {
            throw new PoliciesRepositoryException("DataSource not configured for " + operation);
        }
        try (Connection connection = dataSource.getConnection()) {
            boolean previousAutoCommit = connection.getAutoCommit();
            connection.setAutoCommit(false);
            try {
                T result = work.execute(connection);
                connection.commit();
                return result;
            } catch (SQLException | RuntimeException ex) {
                connection.rollback();
                throw ex;
            } finally {
                connection.setAutoCommit(previousAutoCommit);
            }
        } catch (SQLException ex) {
            throw new PoliciesRepositoryException(
                "PostgreSQL failure during tx " + operation + ": " + ex.getMessage(),
                ex,
                ex.getSQLState()
            );
        }
    }

    @FunctionalInterface
    protected interface SqlWork<T> {
        T execute(Connection connection) throws SQLException;
    }
}
