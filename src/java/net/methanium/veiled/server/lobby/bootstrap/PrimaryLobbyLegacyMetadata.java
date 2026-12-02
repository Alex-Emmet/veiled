package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

final class PrimaryLobbyLegacyMetadata {
    static final String REVIEW_PREFIX = "metadata:";

    record Evidence(String basename, long length, String sha256) {
        Evidence {
            if (basename == null || basename.length() > 255 || !PrimaryLobbyAbandoned.isLegacySlot(basename)
                    || length < 0 || !PrimaryLobbyFiles.isDigest(sha256)) {
                throw new IllegalArgumentException("Invalid legacy lobby metadata evidence");
            }
        }
    }

    record Plan(UUID owner, UUID index, long revision, Evidence evidence) {
        Plan {
            Objects.requireNonNull(owner, "Legacy metadata review requires a save owner");
            Objects.requireNonNull(index, "Legacy metadata review requires a deployment index");
            Objects.requireNonNull(evidence);
            if (revision < 0) throw new IllegalArgumentException("Invalid legacy lobby metadata review revision");
        }

        String reviewDigest() {
            byte[] bytes = StrictJson.GSON.toJson(this).getBytes(StandardCharsets.UTF_8);
            return REVIEW_PREFIX + PrimaryLobbyFiles.digest(bytes);
        }
    }

    record Intent(UUID operation, Plan plan, boolean complete) {
        Intent {
            Objects.requireNonNull(operation, "Missing legacy metadata quarantine operation ID");
            Objects.requireNonNull(plan, "Missing legacy metadata quarantine review");
        }
    }

    private final Path root;
    private final Path operations;
    private final PrimaryLobbyJournalStore store;

    PrimaryLobbyLegacyMetadata(Path root, PrimaryLobbyJournalStore store) {
        this.root = root;
        this.operations = root.resolve("offline-metadata-recovery");
        this.store = store;
    }

    List<Plan> inspect(PrimaryLobbyTransactionIndex index, IoCancellation cancellation) throws IOException {
        var plans = new ArrayList<Plan>();
        try (var files = Files.list(root)) {
            for (Path path : files.sorted().toList()) {
                cancellation.check();
                if (!PrimaryLobbyAbandoned.isLegacySlot(path.getFileName().toString())) continue;

                try {
                    var evidence = observe(path, cancellation);
                    if (evidence != null) plans.add(new Plan(index.saveOwnerId(), index.indexId(), index.revision(), evidence));
                } catch (PrimaryLobbyInstaller.IdentityException unclassified) {
                    System.out.println("Skipped review for unsafe evidence. " + unclassified.getMessage());
                }
            }
        }
        return List.copyOf(plans);
    }

    Path quarantine(PrimaryLobbyOwnership owner, String reviewDigest, IoCancellation cancellation) throws IOException {
        var archived = recover(owner, reviewDigest, cancellation);
        if (archived != null) return archived;

        var plan = inspect(store.index(owner), cancellation).stream().filter(candidate -> candidate.reviewDigest().equals(reviewDigest))
            .findFirst().orElseThrow(() -> invalid("Legacy lobby metadata review is stale. Run inspect-abandoned."));
        var intent = new Intent(UUID.randomUUID(), plan, false);
        Path operation = LobbyDeploymentOperations.begin(operations, intent.operation(), Intent.class, intent);
        return resume(owner, operation, intent, cancellation);
    }

    Path recover(PrimaryLobbyOwnership owner, String reviewDigest, IoCancellation cancellation) throws IOException {
        var reviewedArchive = new ArrayList<Path>(1);
        LobbyDeploymentOperations.recover(operations, Intent.class, cancellation, (operation, intent) -> {
            LobbyDeploymentOperations.requireOwner(operation, owner.ownerId(), intent.plan().owner(), intent.operation());
            Path archive = intent.complete() ? archive(operation, intent.plan()) : resume(owner, operation, intent, cancellation);
            if (reviewDigest != null && reviewDigest.equals(intent.plan().reviewDigest())) {
                if (!intent.plan().evidence().equals(observe(archive, cancellation)) || !reviewedArchive.isEmpty()) {
                    throw invalid("Conflicting legacy lobby metadata archive " + operation);
                }
                reviewedArchive.add(archive);
            }
        });
        return reviewedArchive.isEmpty() ? null : reviewedArchive.getFirst();
    }

    private Path resume(PrimaryLobbyOwnership owner, Path operation, Intent intent, IoCancellation cancellation) throws IOException {
        var plan = intent.plan();
        var index = store.index(owner);
        if (!index.indexId().equals(plan.index()) || index.revision() != plan.revision()) {
            throw invalid("Legacy lobby metadata operation no longer matches the reviewed deployment index: " + operation);
        }

        var expected = plan.evidence();
        Path source = root.resolve(expected.basename());
        Path target = archive(operation, plan);
        var original = observe(source, cancellation);
        var archived = observe(target, cancellation);
        if (expected.equals(original) && archived == null) {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } else if (original != null || !expected.equals(archived)) {
            throw invalid("Conflicting legacy lobby metadata recovery paths: " + operation);
        }

        if (observe(source, cancellation) != null || !expected.equals(observe(target, cancellation))) {
            throw invalid("Legacy lobby metadata archive differs from the review: " + operation);
        }
        DurableFiles.forceFileMove(target, source);
        LobbyDeploymentOperations.write(operation, Intent.class, new Intent(intent.operation(), plan, true));
        return target;
    }

    private static Path archive(Path operation, Plan plan) {
        return operation.resolve(plan.evidence().basename());
    }

    private static Evidence observe(Path path, IoCancellation cancellation) throws IOException {
        cancellation.check();
        BasicFileAttributes prior;
        try {
            prior = attributes(path);
        } catch (NoSuchFileException absent) {
            return null;
        }
        if (!prior.isRegularFile()) {
            throw invalid("Legacy lobby metadata is not a regular file and requires inspection: " + path);
        }
        PackageHashes.Content content;
        try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
            content = PackageHashes.inspect(input, cancellation::check);
        }
        var current = attributes(path);
        if (!current.isRegularFile() || current.size() != content.byteLength() || prior.size() != current.size()
                || !Objects.equals(prior.fileKey(), current.fileKey()) || !prior.lastModifiedTime().equals(current.lastModifiedTime())) {
            throw invalid("Legacy lobby metadata changed during inspection: " + path);
        }
        return new Evidence(path.getFileName().toString(), content.byteLength(), content.sha256());
    }

    private static BasicFileAttributes attributes(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
    }

    private static IOException invalid(String message) {
        return new PrimaryLobbyInstaller.IdentityException(message);
    }
}
