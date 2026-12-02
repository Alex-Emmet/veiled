package net.methanium.veiled.presentation.journal.storage;

import net.methanium.veiled.game.session.state.*;

import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import net.fabricmc.loader.api.FabricLoader;
import net.methanium.veiled.game.session.state.MatchId;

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

    public static Path narrativeBeside(Path journal) {
        String name = journal.getFileName().toString();
        String narrative = name.endsWith(".md")
            ? name.substring(0, name.length() - 3) + ".narrative.md"
            : name + ".narrative.md";
        return journal.resolveSibling(narrative);
    }
}
