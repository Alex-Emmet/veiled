package net.methanium.veiled.tutorial;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import net.methanium.veiled.world.DurableFiles;

public final class TutorialProgressStore {
    private final Path directory;
    private final com.google.gson.Gson json = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
    public TutorialProgressStore(Path directory) { this.directory = directory; }
    public Map<UUID, TutorialProgress> load() throws IOException {
        var result = new HashMap<UUID, TutorialProgress>();
        if (Files.isDirectory(directory)) try (var paths = Files.list(directory)) {
            for (var path : paths.filter(value -> value.toString().endsWith(".json")).toList()) {
                if (Files.size(path) > 256 * 1024) throw new IOException("Tutorial checkpoint is too large: " + path);
                var progress = json.fromJson(Files.readString(path), TutorialProgress.class);
                if (progress == null || !path.getFileName().toString().equals(progress.playerId() + ".json"))
                    throw new IOException("Tutorial checkpoint identity mismatch: " + path);
                result.put(progress.playerId(), progress);
            }
        }
        return Map.copyOf(result);
    }
    public void save(TutorialProgress progress) throws IOException {
        DurableFiles.createDirectories(directory);
        var target = directory.resolve(progress.playerId() + ".json");
        var staged = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(staged, json.toJson(progress));
        DurableFiles.replace(staged, target);
    }
}
