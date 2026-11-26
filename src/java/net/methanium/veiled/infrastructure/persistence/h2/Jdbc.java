package net.methanium.veiled.infrastructure.persistence.h2;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.map.persistence.PathSourceRepository.RepositoryFailure;

final class Jdbc {
    interface Read<T> {
        T read(ResultSet rows) throws SQLException;
    }

    interface Call<T> {
        T run() throws SQLException;
    }

    static <T> T sourceCall(Call<T> call) {
        try {
            return call.run();
        } catch (SQLException failure) {
            throw new RepositoryFailure("H2 source repository operation failed", failure);
        }
    }

    static PreparedStatement prepare(Connection connection, String sql, Object... arguments) throws SQLException {
        var statement = connection.prepareStatement(sql);
        try {
            for (int i = 0; i < arguments.length; i++) statement.setObject(i + 1, arguments[i]);
            return statement;
        } catch (SQLException | RuntimeException failure) {
            try {
                statement.close();
            } catch (SQLException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    static int update(Connection connection, String sql, Object... arguments) throws SQLException {
        try (var statement = prepare(connection, sql, arguments)) {
            return statement.executeUpdate();
        }
    }

    static <T> T one(Connection connection, String sql, Read<T> read, Object... arguments) throws SQLException {
        try (var statement = prepare(connection, sql, arguments); var rows = statement.executeQuery()) {
            return rows.next() ? read.read(rows) : null;
        }
    }

    static <T> List<T> rows(Connection connection, String sql, Read<T> read, Object... arguments) throws SQLException {
        try (var statement = prepare(connection, sql, arguments); var rows = statement.executeQuery()) {
            var result = new ArrayList<T>();
            while (rows.next()) result.add(read.read(rows));
            return result;
        }
    }

    private Jdbc() {}
}
