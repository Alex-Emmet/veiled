package net.methanium.veiled.infrastructure.persistence.h2;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static net.methanium.veiled.map.publication.PublicationRepository.ArtifactWriter;
import static net.methanium.veiled.map.publication.PublicationRepository.Blob;
import static net.methanium.veiled.map.publication.PublicationRepository.Digest;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

class PublicationFiles {
    private final Path root;

    PublicationFiles(Path root) {
        this.root = root;
    }

    Path stage(Path encoded) throws IOException {
        return stage(temporary -> copy(encoded, temporary));
    }

    Path stage(ArtifactWriter writer) throws IOException {
        Path staging = root.resolve("staging");
        DurableFiles.createDirectories(staging);
        var temporary = Files.createTempFile(staging, "artifact-", ".tmp");
        try {
            writer.encode(temporary);
            DurableFiles.forceFile(temporary);
            return temporary;
        } catch (IOException | RuntimeException failure) {
            try {
                Files.deleteIfExists(temporary);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    static void copy(Path encoded, Path temporary) throws IOException {
        try (var input = Files.newInputStream(encoded, NOFOLLOW_LINKS); var output = Files.newOutputStream(temporary)) {
            input.transferTo(output);
        }
    }

    void install(Path staged, Blob blob) throws IOException {
        var target = path(blob.digest());
        DurableFiles.createDirectories(target.getParent());
        try {
            Files.createLink(target, staged);
        } catch (FileAlreadyExistsException existing) {
            verify(target, blob);
        }
        forceInstalled(blob);
    }

    void forceInstalled(Blob blob) throws IOException {
        var target = path(blob.digest());
        DurableFiles.forceDirectory(target.getParent());
        DurableFiles.forceDirectory(root);
        DurableFiles.forceDirectory(root.getParent());
    }

    void quarantine(Digest digest) throws IOException {
        var source = path(digest);
        var target = quarantined(digest);
        var objects = source.getParent();
        var quarantine = target.getParent();
        DurableFiles.createDirectories(objects);
        DurableFiles.createDirectories(quarantine);
        if (Files.exists(source, NOFOLLOW_LINKS)) {
            if (Files.exists(target, NOFOLLOW_LINKS)) throw new IOException("Conflicting quarantined blob " + digest.hex());
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        }
        DurableFiles.forceDirectory(quarantine);
        DurableFiles.forceDirectory(objects);
    }

    void deleteQuarantined(Digest digest) throws IOException {
        var target = quarantined(digest);
        if (Files.isDirectory(target.getParent(), NOFOLLOW_LINKS)) {
            Files.deleteIfExists(target);
            DurableFiles.forceDirectory(target.getParent());
        }
    }

    Path path(Digest digest) {
        return root.resolve("objects").resolve(digest.hex());
    }

    private Path quarantined(Digest digest) {
        return root.resolve("quarantine").resolve(digest.hex());
    }

    static void verify(Path path, Blob blob) throws IOException {
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS) || Files.size(path) != blob.byteLength()) {
            throw new IOException("Missing or invalid blob " + blob.digest().hex());
        }
        try (var input = Files.newInputStream(path, NOFOLLOW_LINKS)) {
            var content = PackageHashes.inspect(input, () -> {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException("Blob verification interrupted");
            });
            if (content.byteLength() != blob.byteLength() || !content.sha256().equals(blob.digest().hex())) {
                throw new IOException("Digest mismatch for blob " + blob.digest().hex());
            }
        }
    }
}
