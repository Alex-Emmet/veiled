package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.Gson;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

public final class MapSaveTransactionStore {
    private static final Gson GSON = MapJson.create();
    private static final int MAX_JOURNAL_BYTES = 34 * 1024 * 1024;
    private final Path root;
    private final List<Path> publicationRoots;
    private record JournalArchive(WeakReference<CartographyDefinition> book, CartographyArchiveRef reference) {}
    private final ConcurrentHashMap<Path, JournalArchive> activeArchives = new ConcurrentHashMap<>();

    public record LoadProblem(Path path, String mapId, String reason) {}
    public record LoadReport(List<MapSaveTransaction> transactions, List<LoadProblem> problems,
            List<CartographyArchive.Opened> archives) implements AutoCloseable {
        public LoadReport(List<MapSaveTransaction> transactions, List<LoadProblem> problems) {
            this(transactions, problems, List.of());
        }

        public LoadReport {
            transactions = List.copyOf(transactions);
            problems = List.copyOf(problems);
            archives = List.copyOf(archives);
        }

        @Override public void close() { closeArchives(archives); }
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
            write(path(transaction.mapId()), transaction, true);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map save transaction for " + transaction.mapId(), failure);
        }
    }

    public void delete(String mapId) {
        try {
            var journal = path(mapId);
            if (Files.deleteIfExists(journal)) DurableFiles.forceDirectory(root);
            activeArchives.remove(journal);
            FileTreeOps.deleteTree(archiveDirectory(journal));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not remove map save transaction for " + mapId, failure);
        }
    }

    public void retainAbandoned(MapSaveTransaction transaction) {
        Path recovery = root.resolve("recovery").resolve("abandoned");
        if (transaction.recoveryId() == null || !transaction.recoveryId().matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid recovery ID");
        }
        String filename = transaction.recoveryId() + ".json";
        try {
            write(recovery.resolve(filename), transaction, false);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not retain abandoned map artifacts for " + transaction.mapId(), failure);
        }
    }

    private void write(Path journal, MapSaveTransaction transaction, boolean active) throws IOException {
        var definition = transaction.targetDefinition();
        CartographyArchiveRef reference = null;
        if (definition.hasCartography()) {
            var prior = active ? activeArchives.get(journal) : null;
            if (prior != null && prior.book().get() == definition.cartography()) {
                reference = prior.reference();
            } else {
                var directory = archiveDirectory(journal);
                requireArchiveDirectory(directory);
                requireArchiveDirectory(directory.resolve("cartography"));
                reference = MapCartographyFiles.install(definition, directory);
                if (active) activeArchives.put(journal, new JournalArchive(new WeakReference<>(definition.cartography()), reference));
            }
        }
        var json = GSON.toJsonTree(transaction.withTargetDefinition(definition.withCartography(null))).getAsJsonObject();
        json.add("targetDefinition", MapCartographyFiles.metadata(definition, reference));
        String encoded = GSON.toJson(json);
        if (encoded.length() > MAX_JOURNAL_BYTES) throw new IOException("Map save journal exceeds its metadata size limit");
        byte[] bytes = encoded.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_JOURNAL_BYTES) throw new IOException("Map save journal exceeds its metadata byte limit");
        StrictJson.parse(bytes);
        DurableFiles.writeUtf8(journal, encoded);
    }

    public boolean hasAbandonedTemplate(String templateId) {
        Path abandoned = root.resolve("recovery").resolve("abandoned");
        if (!Files.isDirectory(abandoned)) return false;
        try (var paths = Files.list(abandoned)) {
            for (Path path : paths.filter(value -> value.getFileName().toString().endsWith(".json")).toList()) {
                try {
                    var transaction = readTransaction(path, null);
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
        LoadReport report = loadIdentities();
        if (report.problems().stream().anyMatch(problem -> problem.mapId() == null || problem.mapId().equals(mapId))) {
            throw new IllegalStateException("Map save journal is unreadable for " + mapId);
        }
        return report.transactions().stream().anyMatch(transaction -> transaction.mapId().equals(mapId));
    }

    public boolean hasTransactionForTemplate(String templateId) {
        LoadReport report = loadIdentities();
        if (!report.problems().isEmpty()) return true;
        return report.transactions().stream().anyMatch(transaction -> transaction.templateId().equals(templateId));
    }

    public List<MapSaveTransaction> loadAll() {
        var report = loadReport();
        if (!report.problems().isEmpty()) {
            report.close();
            var first = report.problems().getFirst();
            throw new IllegalStateException("Could not inspect map save transaction " + first.path() + ": " + first.reason());
        }
        return report.transactions();
    }

    public LoadReport loadReport() {
        return loadReport(null);
    }

    LoadReport loadReport(String mapId) {
        return scan(path -> mapId == null || path.equals(path(mapId)));
    }

    LoadReport loadIdentities() {
        return scan(ignored -> false);
    }

    private LoadReport scan(java.util.function.Predicate<Path> openCartography) {
        try {
            var attributes = Files.readAttributes(root, java.nio.file.attribute.BasicFileAttributes.class);
            if (!attributes.isDirectory()) throw new IllegalStateException("Save transaction path is not a directory: " + root);
        } catch (java.nio.file.NoSuchFileException absent) {
            return new LoadReport(List.of(), List.of());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not inspect save transaction directory", failure);
        }
        var archives = new ArrayList<CartographyArchive.Opened>();
        try (var paths = Files.list(root)) {
            List<MapSaveTransaction> result = new ArrayList<>();
            List<LoadProblem> problems = new ArrayList<>();
            for (Path path : paths.filter(value -> value.getFileName().toString().endsWith(".json"))
                    .sorted().toList()) {
                try {
                    MapSaveTransaction transaction = readTransaction(path, openCartography.test(path) ? archives : null);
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
            return new LoadReport(result, problems, archives);
        } catch (IOException | RuntimeException failure) {
            closeArchives(archives);
            throw new IllegalStateException("Could not load map save transactions", failure);
        }
    }

    private static MapSaveTransaction readTransaction(Path path, List<CartographyArchive.Opened> archives) throws IOException {
        var json = StrictJson.read(path, MAX_JOURNAL_BYTES);
        if (!json.has("targetDefinition") || !json.get("targetDefinition").isJsonObject()) {
            throw new IOException("Missing map save target definition");
        }
        var metadata = json.getAsJsonObject("targetDefinition");
        var reference = MapCartographyFiles.reference(metadata);
        var id = json.get("mapId");
        if (id == null || !id.isJsonPrimitive() || !id.getAsJsonPrimitive().isString()) {
            throw new IOException("Missing map save identity");
        }
        var definition = MapStore.decodeMetadata(metadata, id.getAsString(), false);
        json.remove("targetDefinition");
        var transaction = GSON.fromJson(json, MapSaveTransaction.class);
        if (reference == null) return transaction.withTargetDefinition(definition);

        var directory = archiveDirectory(path);
        requireArchiveDirectory(directory);
        if (!Files.isDirectory(directory.resolve("cartography"), LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Missing map save cartography archive directory");
        }
        var archive = reference.path(directory);
        if (archives == null) {
            MapCartographyFiles.verify(reference, archive);
            return transaction.withTargetDefinition(definition);
        }
        if (!Files.isRegularFile(archive, LinkOption.NOFOLLOW_LINKS) || Files.size(archive) != reference.bytes()) {
            throw new IOException("Missing or corrupt map save cartography archive");
        }
        try (var input = Files.newInputStream(archive, LinkOption.NOFOLLOW_LINKS)) {
            var opened = CartographyArchive.openVerified(input, reference);
            archives.add(opened);
            return transaction.withTargetDefinition(definition.withCartography(opened.document()));
        }
    }

    private static void closeArchives(List<CartographyArchive.Opened> archives) {
        for (var archive : archives) {
            try {
                archive.close();
            } catch (RuntimeException failure) {
                CartographyReadLease.retireBacking("map save journal cartography", archive);
                net.methanium.veiled.Veiled.LOGGER.warn("Could not close recovered cartography archive", failure);
            }
        }
    }

    void removeOrphanedArchives() {
        removeOrphanedArchives(root);
        removeOrphanedArchives(root.resolve("recovery").resolve("abandoned"));
    }

    private static void removeOrphanedArchives(Path directory) {
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.newDirectoryStream(directory, "*.json.assets")) {
            for (var assets : paths) {
                var filename = assets.getFileName().toString();
                if (!filename.matches("[a-z0-9_-]+\\.json\\.assets")) continue;
                var journal = assets.resolveSibling(filename.substring(0, filename.length() - ".assets".length()));
                if (Files.notExists(journal, LinkOption.NOFOLLOW_LINKS) && Files.isDirectory(assets, LinkOption.NOFOLLOW_LINKS)) {
                    FileTreeOps.deleteTree(assets);
                }
            }
        } catch (IOException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not remove orphaned map save archives in {}", directory, failure);
        }
    }

    private static Path archiveDirectory(Path journal) {
        return journal.resolveSibling(journal.getFileName() + ".assets");
    }

    private static void requireArchiveDirectory(Path directory) throws IOException {
        if (Files.exists(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Invalid map save archive directory");
        }
    }

    private Path path(String mapId) {
        if (mapId == null || !mapId.matches("[a-z0-9_-]+")) {
            throw new IllegalArgumentException("Invalid transaction map ID: " + mapId);
        }
        return root.resolve(mapId + ".json");
    }
}
