package net.methanium.veiled.map.persistence;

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
            Path target = path(transaction.mapId());
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.writeUtf8(target, GSON.toJson(transaction));
        } catch (IOException failure) {
            throw new IllegalStateException("Could not persist map deletion transaction for " + transaction.mapId(), failure);
        }
    }

    public record LoadReport(List<MapDeletionTransaction> transactions, List<DeletionRecoveryReport.JournalProblem> problems) {
        public LoadReport {
            problems = List.copyOf(problems);
            transactions = List.copyOf(transactions);
        }
    }

    public LoadReport load() {
        var transactions = new ArrayList<MapDeletionTransaction>();
        var problems = new ArrayList<DeletionRecoveryReport.JournalProblem>();
        try (var paths = Files.list(root)) {
            for (Path file : paths.filter(path -> path.getFileName().toString().endsWith(".json")).sorted().toList()) {
                var fileName = file.getFileName().toString();
                var id = fileName.substring(0, fileName.length() - ".json".length());
                try {
                    var transaction = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MapDeletionTransaction.class);
                    if (transaction == null || transaction.stage() == null
                            || !file.equals(path(transaction.mapId()))
                            || !validId(transaction.templateId())
                            || transaction.artifactRevisions().stream().anyMatch(revision -> revision < 0)
                            || transaction.quarantineId() != null && !transaction.quarantineId().matches("[a-f0-9-]+")) {
                        throw new IllegalStateException("Invalid deletion transaction");
                    }
                    transactions.add(transaction);
                } catch (IOException | RuntimeException failure) {
                    problems.add(new DeletionRecoveryReport.JournalProblem(fileName, validId(id) ? id : null,
                        failure.getClass().getSimpleName()));
                }
            }
        } catch (java.nio.file.NoSuchFileException absent) {
            if (!Files.notExists(root)) problems.add(directoryProblem(absent));
        } catch (IOException | RuntimeException failure) {
            problems.add(directoryProblem(failure));
        }
        return new LoadReport(transactions, problems);
    }

    private DeletionRecoveryReport.JournalProblem directoryProblem(Exception failure) {
        return new DeletionRecoveryReport.JournalProblem(root.getFileName().toString(), null,
            failure.getClass().getSimpleName());
    }

    private static boolean validId(String id) { return id != null && id.matches("[a-z0-9_-]+"); }

    public void delete(String id) {
        try {
            Files.deleteIfExists(path(id));
            if (Files.isDirectory(root)) net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(root);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not remove map deletion transaction for " + id, failure);
        }
    }

    private Path path(String id) {
        if (!validId(id)) throw new IllegalArgumentException("Invalid map ID");
        return root.resolve(id + ".json");
    }
}
