package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.util.AbstractList;
import java.util.HexFormat;
import java.util.Objects;
import java.util.RandomAccess;
import java.util.UUID;

final class PrimaryLobbyIndexPages {
    private static final int UUID_BYTES = 2 * Long.BYTES;
    private static final int PAGE_ENTRIES = 256;

    record Root(UUID saveOwnerId, UUID indexId, UUID migrationEpoch, long revision, UUID activeInstallationId,
            UUID generation, int entries, String sha256) {
        Root {
            Objects.requireNonNull(saveOwnerId);
            Objects.requireNonNull(indexId);
            Objects.requireNonNull(migrationEpoch);
            Objects.requireNonNull(generation);
            if (revision < 0 || entries < 0 || !PrimaryLobbyFiles.isDigest(sha256)) {
                throw new IllegalArgumentException("Invalid primary lobby index root");
            }
        }
    }

    private final Path directory;

    PrimaryLobbyIndexPages(Path root) { directory = root.resolve("deployment-index-pages"); }

    PrimaryLobbyTransactionIndex read(Root root) throws IOException {
        Path file = path(root.indexId(), root.generation());
        PrimaryLobbyFiles.checkFile(file);
        if (Files.size(file) != (long) root.entries() * UUID_BYTES) throw invalid("Invalid primary lobby index length");
        var hash = PackageHashes.sha256Digest();
        try (var input = new DigestInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS), hash)) {
            input.transferTo(OutputStream.nullOutputStream());
        }
        if (!root.sha256().equals(HexFormat.of().formatHex(hash.digest()))) throw invalid("Invalid primary lobby index digest");
        var ids = new PagedIds(file, root);
        return new PrimaryLobbyTransactionIndex(root.saveOwnerId(), root.indexId(), root.migrationEpoch(),
            root.revision(), root.activeInstallationId(), ids);
    }

    Root write(PrimaryLobbyTransactionIndex index) throws IOException {
        var ids = index.knownInstallationIds();
        if (ids instanceof PagedIds paged) {
            return new Root(index.saveOwnerId(), index.indexId(), index.migrationEpoch(), index.revision(),
                index.activeInstallationId(), paged.root.generation(), paged.root.entries(), paged.root.sha256());
        }
        var generation = UUID.randomUUID();
        Path file = path(index.indexId(), generation);
        PrimaryLobbyFiles.mkdir(directory);
        var hash = PackageHashes.sha256Digest();
        try (var output = new DataOutputStream(new BufferedOutputStream(new DigestOutputStream(
                Files.newOutputStream(file, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), hash)))) {
            for (UUID id : ids) {
                output.writeLong(id.getMostSignificantBits());
                output.writeLong(id.getLeastSignificantBits());
            }
        }
        DurableFiles.forceFile(file);
        DurableFiles.forceDirectory(directory);
        return new Root(index.saveOwnerId(), index.indexId(), index.migrationEpoch(), index.revision(),
            index.activeInstallationId(), generation, ids.size(), HexFormat.of().formatHex(hash.digest()));
    }

    void reclaim(Root root) throws IOException {
        Path keep = path(root.indexId(), root.generation());
        PrimaryLobbyFiles.checkDirectories(directory);
        boolean deleted = false;
        String prefix = root.indexId() + "-";
        try (var files = Files.newDirectoryStream(directory)) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                if (file.equals(keep) || !name.startsWith(prefix) || !name.endsWith(".bin")) continue;
                String generation = name.substring(prefix.length(), name.length() - 4);
                if (!generation.matches("[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}")) continue;
                PrimaryLobbyFiles.checkFile(file);
                Files.delete(file);
                deleted = true;
            }
        }
        if (deleted) DurableFiles.forceDirectory(directory);
    }

    private Path path(UUID index, UUID generation) { return directory.resolve(index + "-" + generation + ".bin"); }

    static final class PagedIds extends AbstractList<UUID> implements RandomAccess {
        private final Path file;
        private final Root root;
        private int first = -1;
        private UUID[] page = {};

        private PagedIds(Path file, Root root) {
            this.file = file;
            this.root = root;
        }

        @Override public int size() { return root.entries(); }

        @Override public UUID get(int index) {
            Objects.checkIndex(index, size());
            if (first < 0 || index < first || index - first >= page.length) {
                load(index / PAGE_ENTRIES * PAGE_ENTRIES);
            }
            return page[index - first];
        }

        private void load(int offset) {
            var bytes = ByteBuffer.allocate(Math.min(PAGE_ENTRIES, size() - offset) * UUID_BYTES);
            try (var input = FileChannel.open(file, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
                input.position((long) offset * UUID_BYTES);
                while (bytes.hasRemaining()) {
                    if (input.read(bytes) < 0) throw new EOFException("Truncated primary lobby index page");
                }
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read primary lobby index page " + file, failure);
            }
            bytes.flip();
            var decoded = new UUID[bytes.remaining() / UUID_BYTES];
            for (int entry = 0; entry < decoded.length; entry++) decoded[entry] = new UUID(bytes.getLong(), bytes.getLong());
            page = decoded;
            first = offset;
        }
    }

    private static IOException invalid(String message) { return new PrimaryLobbyInstaller.IdentityException(message); }
}
