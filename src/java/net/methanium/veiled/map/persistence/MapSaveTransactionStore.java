package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.Gson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

public final class MapSaveTransactionStore {
    private static final Gson GSON = MapJson.create();
    private final Path root;
    private final List<Path> publicationRoots;

    public record LoadProblem(Path path, String mapId, String reason) {}
    public record LoadReport(List<MapSaveTransaction> transactions, List<LoadProblem> problems) {
        public LoadReport {
            transactions = List.copyOf(transactions);
            problems = List.copyOf(problems);
        }
    }

    public MapSaveTransactionStore(Path root, Path... publicationRoots) {
        this.root = root;
        this.publicationRoots = List.of(publicationRoots);
    }

    void requireDurablePublication() throws IOException {
        requireDurableDirectory(root);
        for (Path directory : publicationRoots) requireDurableDirectory(directory);
    }

    private static void requireDurableDirectory(Path directory) throws IOException {
        try {
            DurableFiles.createDirectories(directory);
            DurableFiles.forceDirectory(directory);
            Path source = Files.createTempFile(directory, ".publication-check-", ".tmp");
            try {
                Path target = Files.createTempFile(directory, ".publication-check-", ".tmp");
                try {
                    DurableFiles.forceFile(source);
                    Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    DurableFiles.forceDirectory(directory);
                } finally {
                    Files.deleteIfExists(target);
                }
            } finally {
                Files.deleteIfExists(source);
            }
            DurableFiles.forceDirectory(directory);
        } catch (IOException | UnsupportedOperationException failure) {
            throw new IOException("Map publication storage requires directory forcing and atomic replacement", failure);
        }
    }

    public void write(MapSaveTransaction transaction) {
        try {
            Path target = path(transaction.mapId());
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.writeUtf8(target, GSON.toJson(transaction));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map save transaction for " + transaction.mapId(), failure);
        }
    }

    public void delete(String mapId) {
        try {
            if (Files.deleteIfExists(path(mapId))) net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(root);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not remove map save transaction for " + mapId, failure);
        }
    }

    public void retainAbandoned(MapSaveTransaction transaction) {
        Path recovery = root.resolve("recovery").resolve("abandoned");
        if (transaction.recoveryId() == null) throw new IllegalArgumentException("Missing recovery ID");
        String filename = transaction.recoveryId() + ".json";
        try {
            Path target = recovery.resolve(filename);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.writeUtf8(target, GSON.toJson(transaction));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not retain abandoned map artifacts for " + transaction.mapId(), failure);
        }
    }

    public boolean hasAbandonedTemplate(String templateId) {
        Path abandoned = root.resolve("recovery").resolve("abandoned");
        if (!Files.isDirectory(abandoned)) return false;
        try (var paths = Files.list(abandoned)) {
            for (Path path : paths.filter(value -> value.getFileName().toString().endsWith(".json")).toList()) {
                try {
                    var transaction = GSON.fromJson(net.methanium.veiled.hosting.catalogue.json.StrictJson.read(path, 34 * 1024 * 1024), MapSaveTransaction.class);
                    if (transaction == null || transaction.templateId() == null) return true;
                    if (transaction.templateId().equals(templateId)) return true;
                } catch (IOException | RuntimeException failure) {
                    return true;
                }
            }
            return false;
        } catch (IOException failure) {
            throw new IllegalStateException("Could not inspect abandoned map artifacts", failure);
        }
    }

    public boolean hasTransactionForMap(String mapId) {
        LoadReport report = loadReport();
        if (report.problems().stream().anyMatch(problem -> problem.mapId() == null || problem.mapId().equals(mapId))) {
            throw new IllegalStateException("Map save journal is unreadable for " + mapId);
        }
        return report.transactions().stream().anyMatch(transaction -> transaction.mapId().equals(mapId));
    }

    public boolean hasTransactionForTemplate(String templateId) {
        LoadReport report = loadReport();
        if (!report.problems().isEmpty()) return true;
        return report.transactions().stream().anyMatch(transaction -> transaction.templateId().equals(templateId));
    }

    public List<MapSaveTransaction> loadAll() {
        var report = loadReport();
        if (!report.problems().isEmpty()) {
            var first = report.problems().getFirst();
            throw new IllegalStateException("Could not inspect map save transaction " + first.path() + ": " + first.reason());
        }
        return report.transactions();
    }

    public LoadReport loadReport() {
        try {
            var attributes = Files.readAttributes(root, java.nio.file.attribute.BasicFileAttributes.class);
            if (!attributes.isDirectory()) throw new IllegalStateException("Save transaction path is not a directory: " + root);
        } catch (java.nio.file.NoSuchFileException absent) {
            return new LoadReport(List.of(), List.of());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not inspect save transaction directory", failure);
        }
        try (var paths = Files.list(root)) {
            List<MapSaveTransaction> result = new ArrayList<>();
            List<LoadProblem> problems = new ArrayList<>();
            for (Path path : paths.filter(value -> value.getFileName().toString().endsWith(".json"))
                    .sorted().toList()) {
                try {
                    var json = net.methanium.veiled.hosting.catalogue.json.StrictJson.read(path, 34 * 1024 * 1024);
                    if (json.has("targetDefinition") && json.get("targetDefinition").isJsonObject()) {
                        json.add("targetDefinition", GSON.toJsonTree(MapStore.migrate(json.getAsJsonObject("targetDefinition"))));
                    }
                    MapSaveTransaction transaction = GSON.fromJson(json, MapSaveTransaction.class);
                    if (transaction == null || transaction.targetDefinition() == null || transaction.stage() == null
                            || !path.equals(path(transaction.mapId()))
                            || !transaction.mapId().equals(transaction.targetDefinition().id())
                            || !transaction.templateId().equals(transaction.targetDefinition().worldTemplateId())
                            || transaction.targetRevision() != transaction.targetDefinition().revision()) {
                        throw new IllegalStateException("Invalid map save transaction");
                    }
                    result.add(transaction);
                } catch (IOException | RuntimeException failure) {
                    String filename = path.getFileName().toString();
                    String id = filename.substring(0, filename.length() - ".json".length());
                    if (!id.matches("[a-z0-9_-]+")) id = null;
                    problems.add(new LoadProblem(path, id, failure.toString()));
                    net.methanium.veiled.Veiled.LOGGER.error("Map save transaction cannot be read and was retained: {}", path, failure);
                }
            }
            return new LoadReport(result, problems);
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
