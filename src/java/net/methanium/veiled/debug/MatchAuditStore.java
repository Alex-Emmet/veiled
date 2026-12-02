package net.methanium.veiled.debug;

import net.methanium.veiled.game.session.state.*;

import java.io.IOException;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.game.session.state.MatchId;

public class MatchAuditStore implements net.methanium.veiled.game.session.contract.MatchAuditOutput {
    private final Path directory;

    public MatchAuditStore(Path directory) { this.directory = directory; }

    public static MatchAuditStore defaultStore() {
        return new MatchAuditStore(FabricLoader.getInstance().getConfigDir().resolve("veiled").resolve("logs"));
    }

    public void save(long seed, MatchAuditLog log) throws IOException {
        save(directory.resolve(seed + ".jsonl"), log);
    }

    public void save(MatchId matchId, long seed, MatchAuditLog log) throws IOException {
        save(directory.resolve(matchId + "-" + Long.toUnsignedString(seed) + ".jsonl"), log);
    }

    public void save(Path path, MatchAuditLog log) throws IOException { save(path, log.entries()); }

    public void save(Path path, java.util.List<AuditEntry> entries) throws IOException {
        write(path, entries);
    }

    private static void write(Path path, java.util.List<AuditEntry> entries) throws IOException {
        if (path.getParent() != null) java.nio.file.Files.createDirectories(path.getParent());
        var gson = new com.google.gson.Gson();
        try (var writer = java.nio.file.Files.newBufferedWriter(path, java.nio.charset.StandardCharsets.UTF_8)) {
            for (var entry : entries) { writer.write(gson.toJson(entry)); writer.newLine(); }
        }
    }

    @FunctionalInterface public interface PreparedWrite extends net.methanium.veiled.game.session.contract.MatchAuditOutput.PreparedWrite {}

    public PreparedWrite prepare(MatchId matchId, long seed, MatchAuditLog log) {
        var path = directory.resolve(matchId + "-" + Long.toUnsignedString(seed) + ".jsonl");
        var entries = log.entries();
        return () -> write(path, entries);
    }
}
