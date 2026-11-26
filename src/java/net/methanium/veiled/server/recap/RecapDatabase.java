package net.methanium.veiled.server.recap;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Properties;
import org.h2.Driver;

final class RecapDatabase {
    private RecapDatabase() {}

    static Connection open(Path directory, String database, String options) throws SQLException {
        String path = directory.toAbsolutePath().resolve(database).toString();
        if (path.chars().anyMatch(character -> ";\\\r\n\u0000".indexOf(character) >= 0)) {
            throw new SQLException("Invalid recap index path");
        }
        var credentials = new Properties();
        credentials.setProperty("user", "sa");
        return new Driver().connect("jdbc:h2:file:" + path + ";DB_CLOSE_ON_EXIT=FALSE" + options, credentials);
    }

    static void closeAfterFailedOpen(Connection connection, Throwable failure) {
        try {
            connection.close();
        } catch (SQLException closing) {
            failure.addSuppressed(closing);
        }
    }
}
