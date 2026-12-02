package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;

final class H2Transactions {
    record Settlement<T>(T outcome, Exception uncertainty, Optional<Exception> cleanupFailure) {}

    static <T> T write(Connection connection, H2SourceDatabase.Task<T> work) throws SQLException {
        connection.setAutoCommit(false);
        try {
            T result = work.run(connection);
            connection.commit();
            return result;
        } catch (SQLException | RuntimeException failure) {
            rollback(connection, failure);
            throw failure;
        }
    }

    static <T> Settlement<T> settle(Connection connection, H2SourceDatabase.Task<T> work) throws SQLException {
        T outcome;
        try {
            connection.setAutoCommit(false);
            outcome = work.run(connection);
        } catch (SQLException | RuntimeException failure) {
            rollback(connection, failure);
            var cleanup = close(connection);
            if (cleanup != null) failure.addSuppressed(cleanup);
            throw failure;
        }
        try {
            connection.commit();
        } catch (SQLException | RuntimeException failure) {
            var cleanup = close(connection);
            if (cleanup != null) failure.addSuppressed(cleanup);
            return new Settlement<>(null, failure, Optional.empty());
        }
        return new Settlement<>(outcome, null, Optional.ofNullable(close(connection)));
    }

    private static void rollback(Connection connection, Throwable original) {
        try {
            connection.rollback();
        } catch (SQLException | RuntimeException failure) {
            original.addSuppressed(failure);
        }
    }

    private static Exception close(Connection connection) {
        try {
            connection.close();
            return null;
        } catch (SQLException | RuntimeException failure) {
            return failure;
        }
    }

    private H2Transactions() {}
}
