package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;

public final class MapDeletionTransactionStore {
    private static final Gson GSON = new Gson();
    private final Path root;

    public MapDeletionTransactionStore(Path root) { this.root = root; }

    public void save(MapDeletionTransaction transaction) {
        try {
            net.methanium.veiled.world.DurableFiles.createDirectories(root);
            Path target = path(transaction.mapId());
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(transaction), StandardCharsets.UTF_8);
            net.methanium.veiled.world.DurableFiles.replace(temporary, target);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map deletion transaction for " + transaction.mapId(), failure);
        }
    }

    public List<MapDeletionTransaction> loadAll() {
        if (!Files.isDirectory(root)) return List.of();
        try (var paths = Files.list(root)) {
            List<MapDeletionTransaction> result = new ArrayList<>();
            for (Path file : paths.filter(path -> path.getFileName().toString().endsWith(".json")).sorted().toList()) {
                try {
                    var transaction = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MapDeletionTransaction.class);
                    if (transaction == null || transaction.stage() == null || transaction.mapId() == null
                            || transaction.quarantineId() != null && !transaction.quarantineId().matches("[a-f0-9-]+")
                            || !file.equals(path(transaction.mapId()))) throw new IllegalStateException("Invalid deletion transaction");
                    result.add(transaction);
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error("Map deletion transaction cannot be read and was retained: {}", file, failure);
                    throw failure;
                }
            }
            return List.copyOf(result);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load map deletion transactions", failure);
        }
    }

    public void delete(String id) {
        try {
            if (Files.deleteIfExists(path(id))) net.methanium.veiled.world.DurableFiles.forceDirectory(root);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not remove map deletion transaction for " + id, failure);
        }
    }

    private Path path(String id) {
        if (id == null || !id.matches("[a-z0-9_-]+")) throw new IllegalArgumentException("Invalid map ID");
        return root.resolve(id + ".json");
    }
}
