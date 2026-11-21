package net.methanium.veiled.server.lobby.bootstrap;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class PrimaryLobbyJournalStore {
    static final List<String> DIRECTORIES = List.of("region", "entities", "poi");
    private static final Gson JSON = ExactIntegers.configure(new GsonBuilder()).create();

    enum Phase { PREPARING, STAGED, CUTOVER, INSTALLED, COMMITTED, ROLLING_BACK, ROLLED_BACK }
    enum Step { UNTOUCHED, BACKUP_INTENT, BACKED_UP, INSTALL_INTENT, INSTALLED }

    record DirectoryProgress(String name, String originalDigest, String candidateDigest, Step step) {
        DirectoryProgress {
            if (!DIRECTORIES.contains(name)
                    || originalDigest != null && !PrimaryLobbyFiles.isDigest(originalDigest)
                    || candidateDigest != null && !PrimaryLobbyFiles.isDigest(candidateDigest)) {
                throw new IllegalArgumentException("Invalid primary lobby directory record");
            }
            Objects.requireNonNull(step);
        }

        DirectoryProgress step(Step next) {
            return new DirectoryProgress(name, originalDigest, candidateDigest, next);
        }

        DirectoryProgress staged(String digest) {
            return new DirectoryProgress(name, originalDigest, Objects.requireNonNull(digest), step);
        }
    }

    record Journal(PrimaryLobbyReceipt candidate, PrimaryLobbyReceipt previous, Phase phase,
            List<DirectoryProgress> directories) {
        Journal {
            Objects.requireNonNull(candidate);
            Objects.requireNonNull(phase);
            directories = List.copyOf(directories);
            if (previous != null && (!previous.saveOwnerId().equals(candidate.saveOwnerId())
                    || previous.installationId().equals(candidate.installationId()))) {
                throw new IllegalArgumentException("Invalid prior primary lobby receipt");
            }
            if (!directories.stream().map(DirectoryProgress::name).toList().equals(DIRECTORIES)) {
                throw new IllegalArgumentException("Invalid primary lobby directory inventory");
            }
            for (var directory : directories) {
                if (directory.step() != Step.UNTOUCHED && directory.candidateDigest() == null
                        || phase == Phase.STAGED && directory.candidateDigest() == null
                        || (phase == Phase.PREPARING || phase == Phase.STAGED) && directory.step() != Step.UNTOUCHED
                        || (phase == Phase.INSTALLED || phase == Phase.COMMITTED) && directory.step() != Step.INSTALLED) {
                    throw new IllegalArgumentException("Invalid primary lobby transaction progress");
                }
            }
        }

        UUID id() {
            return candidate.installationId();
        }

        Journal phase(Phase next) {
            return new Journal(candidate, previous, next, directories);
        }

        Journal directory(DirectoryProgress progress) {
            var changed = new java.util.ArrayList<>(directories);
            changed.set(DIRECTORIES.indexOf(progress.name()), progress);
            return new Journal(candidate, previous, phase, changed);
        }
    }

    private final Path root;

    PrimaryLobbyJournalStore(Path root) {
        this.root = root;
    }

    Journal journal() throws IOException {
        return readOptional(root.resolve("journal.json"), Journal.class);
    }

    void journal(Journal journal) throws IOException {
        PrimaryLobbyFiles.write(root.resolve("journal.json"), JSON.toJson(journal));
    }

    PrimaryLobbyReceipt installed() throws IOException {
        return readOptional(root.resolve("installed.json"), PrimaryLobbyReceipt.class);
    }

    void installed(PrimaryLobbyReceipt receipt) throws IOException {
        Path file = root.resolve("installed.json");
        if (receipt != null) {
            PrimaryLobbyFiles.write(file, JSON.toJson(receipt));
        } else if (PrimaryLobbyFiles.exists(file)) {
            PrimaryLobbyFiles.checkFile(file);
            java.nio.file.Files.delete(file);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(root);
        }
    }

    PrimaryLobbyReceipt lastReady() throws IOException {
        return readOptional(root.resolve("last-ready.json"), PrimaryLobbyReceipt.class);
    }

    void forceLastReady() throws IOException {
        var file = root.resolve("last-ready.json");
        PrimaryLobbyFiles.checkFile(file);
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceFile(file);
        net.methanium.veiled.infrastructure.world.storage.DurableFiles.forceDirectory(root);
    }

    void lastReady(PrimaryLobbyReceipt receipt) throws IOException {
        PrimaryLobbyFiles.write(root.resolve("last-ready.json"), JSON.toJson(receipt));
    }

    private static <T> T readOptional(Path file, Class<T> type) throws IOException {
        return PrimaryLobbyFiles.exists(file) ? read(file, type) : null;
    }

    static <T> T read(Path file, Class<T> type) throws IOException {
        PrimaryLobbyFiles.checkFile(file);
        var value = StrictJson.read(file, 32 * 1024);
        try {
            T decoded = JSON.fromJson(value, type);
            if (decoded == null || !JSON.toJsonTree(decoded).equals(value)) {
                throw new IOException("Noncanonical primary lobby metadata " + file);
            }
            return decoded;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid primary lobby metadata " + file, invalid);
        }
    }
}
