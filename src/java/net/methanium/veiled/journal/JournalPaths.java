package net.methanium.veiled.journal;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.game.MatchId;

public final class JournalPaths {
    private static final DateTimeFormatter TIMESTAMP =
        DateTimeFormatter.ofPattern("uuuu-MM-dd_HH-mm-ss-SSS");

    private JournalPaths() {}

    public static Path newMatch(MatchId matchId, long seed) {
        String filename = LocalDateTime.now().format(TIMESTAMP)
            + "_" + matchId + "_seed-" + Long.toUnsignedString(seed) + ".md";
        return FabricLoader.getInstance().getGameDir()
            .resolve("journals").resolve(filename);
    }
}
