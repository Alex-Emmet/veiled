package net.methanium.veiled.map;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;

public final class MapSaveTransactionStore {
    private static final Gson GSON = MapJson.create();
    private final Path root;

    public MapSaveTransactionStore(Path root) {
        this.root = root;
    }

    public void write(MapSaveTransaction transaction) {
        try {
            net.methanium.veiled.world.DurableFiles.createDirectories(root);
            Path target = path(transaction.mapId());
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, GSON.toJson(transaction), StandardCharsets.UTF_8);
            net.methanium.veiled.world.DurableFiles.replace(temporary, target);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map save transaction for " + transaction.mapId(), failure);
        }
    }

    public void delete(String mapId) {
        try {
            if (Files.deleteIfExists(path(mapId))) net.methanium.veiled.world.DurableFiles.forceDirectory(root);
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
                var json = com.google.gson.JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
                if (json.has("targetDefinition") && json.get("targetDefinition").isJsonObject()) {
                    json.add("targetDefinition", GSON.toJsonTree(MapStore.migrate(json.getAsJsonObject("targetDefinition"))));
                }
                MapSaveTransaction transaction = GSON.fromJson(json, MapSaveTransaction.class);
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
