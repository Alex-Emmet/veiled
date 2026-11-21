package net.methanium.veiled.server.setup;

import net.methanium.veiled.server.*;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import net.fabricmc.loader.api.FabricLoader;

public final class WaitingRosterStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path file;

    public WaitingRosterStore(Path file) { this.file = file; }

    public static WaitingRosterStore defaultStore() {
        return new WaitingRosterStore(FabricLoader.getInstance().getConfigDir()
            .resolve("veiled").resolve("roster.json"));
    }

    private record Data(List<WaitingRoster.Entry> entries) {}

    Path path() { return file; }

    public WaitingRoster load() {
        WaitingRoster roster = new WaitingRoster();
        if (Files.notExists(file)) return roster;
        try {
            Data data = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Data.class);
            if (data == null || data.entries() == null) throw new IOException("Missing legacy roster entries");
            WaitingRoster.validateEntries(data.entries());
            for (var entry : data.entries())
                roster.restore(entry.playerId(), entry.lastKnownName(), entry.state());
            return roster;
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Unable to load Veiled roster", failure);
        }
    }

    public void save(WaitingRoster roster) {
        try {
            Files.createDirectories(file.getParent());
            Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(new Data(roster.entries())), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Unable to save Veiled roster", failure);
        }
    }
}
