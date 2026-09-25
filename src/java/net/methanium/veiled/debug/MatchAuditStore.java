package net.methanium.veiled.debug;

import java.io.IOException;
import java.nio.file.Path;
import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.game.MatchId;

public final class MatchAuditStore {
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

    public void save(Path path, MatchAuditLog log) throws IOException { log.save(path); }
}
