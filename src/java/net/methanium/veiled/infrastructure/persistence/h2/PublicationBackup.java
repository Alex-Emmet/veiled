package net.methanium.veiled.infrastructure.persistence.h2;

import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardCopyOption.ATOMIC_MOVE;
import static net.methanium.veiled.map.publication.PublicationRepository.Blob;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.List;
import java.util.zip.ZipInputStream;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;

final class PublicationBackup {
    private static final String ARCHIVE = "database.zip";
    private static final String MANIFEST = "reachability.bin";
    private static final String BLOBS = "publication-blobs";
    private static final String DATABASE = "map-source.mv.db";
    private static final String MARKER = ".veiled-h2-source";

    static void write(H2SourceDatabase database, PublicationFiles live, PublicationBlobReferences references,
            Path directory) throws IOException, SQLException {
        Path target = requireEmpty(directory);
        var snapshot = new Snapshot();
        try (snapshot) {
            database.backupBarrier(connection -> {
                try (var statement = Jdbc.prepare(connection, "BACKUP TO ?", target.resolve(ARCHIVE).toString())) {
                    statement.execute();
                }
                snapshot.blobs = PublicationBlobReferences.reachable(connection);
                snapshot.pin = references.pin(snapshot.blobs);
                return null;
            });
            var copied = new PublicationFiles(target.resolve(BLOBS));
            copyBlobs(live, copied, snapshot.blobs);
            H2SourceDatabase.writeOwnerMarker(target.resolve(MARKER));
            DurableFiles.forceFile(target.resolve(ARCHIVE));
            writeManifest(target, snapshot.blobs);
            DurableFiles.forceDirectory(target);
            DurableFiles.forceDirectory(target.getParent());
        }
    }

    static void restore(Path backup, Path directory) throws IOException, SQLException {
        Path target = requireEmpty(directory);
        Path staging = Files.createTempDirectory(target, "restore-");
        try {
            extractDatabase(backup.resolve(ARCHIVE), staging.resolve(DATABASE));
            Files.copy(backup.resolve(MARKER), staging.resolve(MARKER));
            try (var restored = H2SourceDatabase.openForRestore(staging)) {
                var blobs = restored.read(PublicationBlobReferences::reachable);
                checkManifest(backup, blobs);
                copyBlobs(new PublicationFiles(backup.resolve(BLOBS)), new PublicationFiles(staging.resolve(BLOBS)), blobs);
            }
            DurableFiles.forceFile(staging.resolve(DATABASE));
            DurableFiles.forceFile(staging.resolve(MARKER));
            Files.move(staging.resolve(DATABASE), target.resolve(DATABASE), ATOMIC_MOVE);
            if (Files.isDirectory(staging.resolve(BLOBS), NOFOLLOW_LINKS)) {
                Files.move(staging.resolve(BLOBS), target.resolve(BLOBS), ATOMIC_MOVE);
            }
            DurableFiles.forceDirectory(target);
            DurableFiles.forceDirectory(target.getParent());
            Files.move(staging.resolve(MARKER), target.resolve(MARKER), ATOMIC_MOVE);
            DurableFiles.forceDirectory(target);
        } finally {
            FileTreeOps.deleteTree(staging);
        }
    }

    private static void copyBlobs(PublicationFiles source, PublicationFiles target, List<Blob> blobs) throws IOException {
        for (var blob : blobs) {
            var staged = target.stage(source.path(blob.digest()));
            try {
                PublicationFiles.verify(staged, blob);
                target.install(staged, blob);
            } finally {
                Files.deleteIfExists(staged);
            }
        }
    }

    private static void writeManifest(Path target, List<Blob> blobs) throws IOException {
        var manifest = target.resolve(MANIFEST);
        try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(manifest)))) {
            output.writeInt(blobs.size());
            for (var blob : blobs) writeBlob(output, blob);
        }
        DurableFiles.forceFile(manifest);
    }

    static void writeBlob(DataOutputStream output, Blob blob) throws IOException {
        output.writeUTF(blob.digest().hex());
        output.writeLong(blob.byteLength());
        output.writeUTF(blob.mediaKind());
    }

    private static void checkManifest(Path backup, List<Blob> blobs) throws IOException {
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(backup.resolve(MANIFEST))))) {
            if (input.readInt() != blobs.size()) throw new IOException("Backup reachability count does not match its database");
            for (var blob : blobs) {
                if (!blob.digest().hex().equals(input.readUTF()) || blob.byteLength() != input.readLong()
                        || !blob.mediaKind().equals(input.readUTF())) {
                    throw new IOException("Backup reachability entry does not match its database");
                }
            }
            if (input.read() != -1) throw new IOException("Unexpected backup reachability data");
        }
    }

    private static void extractDatabase(Path archive, Path target) throws IOException {
        try (var input = new ZipInputStream(Files.newInputStream(archive))) {
            var entry = input.getNextEntry();
            if (entry == null || !entry.getName().equals(DATABASE)) throw new IOException("Unexpected H2 backup layout");
            Files.copy(input, target);
            if (input.getNextEntry() != null) throw new IOException("Unexpected extra file in H2 backup");
        }
    }

    private static Path requireEmpty(Path directory) throws IOException {
        Path target = directory.toRealPath();
        try (var entries = Files.list(target)) {
            if (entries.findAny().isPresent()) throw new IOException("Publication backup and restore require empty directories");
        }
        return target;
    }

    private static final class Snapshot implements AutoCloseable {
        List<Blob> blobs;
        PublicationBlobReferences.Pin pin;

        @Override
        public void close() {
            if (pin != null) pin.close();
        }
    }

    private PublicationBackup() {}
}
