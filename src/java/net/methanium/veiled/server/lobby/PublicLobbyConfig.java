package net.methanium.veiled.server.lobby;

import java.io.IOException;
import java.nio.file.*;
import java.util.Properties;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public record PublicLobbyConfig(boolean enabled, String release) {
    public static PublicLobbyConfig load(Path path) {
        var values = properties(path);
        return new PublicLobbyConfig(Boolean.parseBoolean(values.getProperty("publicLobby.enabled", "false")),
            values.getProperty("publicLobby.release", ""));
    }
    private static Properties properties(Path path) {
        var values = new Properties();
        if (Files.exists(path)) try (var reader = Files.newBufferedReader(path)) { values.load(reader); }
        catch (IOException failure) { throw new IllegalStateException("Cannot read public lobby configuration", failure); }
        return values;
    }
    public static void select(Path path, String release) throws IOException {
        if (!release.matches("[a-z0-9][a-z0-9._-]*")) throw new IllegalArgumentException("Invalid release ID");
        var values = properties(path);
        values.setProperty("publicLobby.release", release);
        values.setProperty("publicLobby.enabled", "true");
        DurableFiles.createDirectories(path.getParent());
        var staged = path.resolveSibling(path.getFileName() + ".tmp");
        try (var writer = Files.newBufferedWriter(staged)) { values.store(writer, "Veiled world configuration"); }
        DurableFiles.replace(staged, path);
    }
}
