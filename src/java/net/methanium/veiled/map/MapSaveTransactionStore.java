package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

public final class MapSaveTransactionStore {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private final Path root;

    public MapSaveTransactionStore(Path root) {
        this.root = root;
    }

    public void write(MapSaveTransaction transaction) {
        try {
            Files.createDirectories(root);
            Path target = path(transaction.mapId());
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(transaction), StandardCharsets.UTF_8);
            try {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map save transaction for " + transaction.mapId(), failure);
        }
    }

    public void delete(String mapId) {
        try {
            Files.deleteIfExists(path(mapId));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not remove map save transaction for " + mapId, failure);
        }
    }

    public List<MapSaveTransaction> loadAll() {
        if (!Files.isDirectory(root)) return List.of();
        try (var paths = Files.list(root)) {
            List<MapSaveTransaction> result = new ArrayList<>();
            for (Path path : paths.filter(value -> value.getFileName().toString().endsWith(".json"))
                    .sorted().toList()) {
                MapSaveTransaction transaction = GSON.fromJson(
                    Files.readString(path, StandardCharsets.UTF_8), MapSaveTransaction.class);
                if (transaction == null || transaction.targetDefinition() == null || transaction.stage() == null
                        || !path.equals(path(transaction.mapId()))
                        || !transaction.mapId().equals(transaction.targetDefinition().id())
                        || !transaction.templateId().equals(transaction.targetDefinition().worldTemplateId())
                        || transaction.targetRevision() != transaction.targetDefinition().revision()) {
                    throw new IllegalStateException("Invalid map save transaction: " + path);
                }
                result.add(transaction);
            }
            return List.copyOf(result);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not load map save transactions", failure);
        }
    }

    private Path path(String mapId) {
        if (mapId == null || !mapId.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid transaction map ID: " + mapId);
        }
        return root.resolve(mapId + ".json");
    }
}
