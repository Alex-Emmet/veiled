package net.methanium.veiled.server.lobby.inventory;

import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;
import net.methanium.veiled.server.lobby.bootstrap.VerifiedLobbyBundle.BundleLease;

public final class LobbyArtifactInventoryReader {
    static final int ROOT_BYTES = 8_192;
    static final int PAGE_BYTES = 512 * 1024;
    static final int PAGE_ENTRIES = 512;

    public record Root(int format, long pages, String firstSha256, String contentSha256, long entries,
            long totalBytes, boolean pinnedNavigation, LobbyRelease.Artifact cartography) {
        public Root {
            PackagePaths.requireHash(firstSha256);
            PackagePaths.requireHash(contentSha256);
            if (format != 1 || pages <= 0 || entries < pages || totalBytes < 0)
                throw new IllegalArgumentException("Invalid lobby inventory root");
        }
    }

    public record Page(long ordinal, List<LobbyRelease.Artifact> rows, String nextSha256) {
        public Page {
            rows = List.copyOf(rows);
            if (ordinal < 0 || rows.isEmpty() || rows.size() > PAGE_ENTRIES)
                throw new IllegalArgumentException("Invalid lobby inventory page");
            if (nextSha256 != null) PackagePaths.requireHash(nextSha256);
        }
    }

    private LobbyArtifactInventoryReader() {}

    public static LobbyArtifactInventory.Cursor inline(List<LobbyRelease.Artifact> artifacts, IoCancellation cancellation) {
        List<LobbyRelease.Artifact> ordered = artifacts;
        for (int index = 1; index < artifacts.size(); index++) {
            cancellation.check();
            if (artifacts.get(index - 1).path().compareTo(artifacts.get(index).path()) > 0) {
                ordered = artifacts.stream().sorted(java.util.Comparator.comparing(LobbyRelease.Artifact::path)).toList();
                break;
            }
        }
        var rows = ordered.iterator();
        return new LobbyArtifactInventory.Cursor() {
            private boolean closed;
            @Override public LobbyRelease.Artifact next() throws IOException {
                cancellation.check();
                if (closed) throw new IOException("Lobby inventory cursor is closed");
                return rows.hasNext() ? rows.next() : null;
            }
            @Override public void close() { closed = true; }
        };
    }

    public static LobbyArtifactInventory.Cursor open(Path metadata, LobbyArtifactInventory inventory,
            SpatialArtifactPins.Pin lease, IoCancellation cancellation) throws IOException {
        if (inventory instanceof LobbyArtifactInventory.Inline inline) {
            lease.close();
            return inline(inline.rows(), cancellation);
        }
        var reference = (LobbyArtifactInventory.Paged) inventory;
        try {
            var path = PackagePaths.resolve(metadata, reference.locator());
            var root = verifiedDescriptor(metadata, path, reference, cancellation);
            return new VerifiedRoot(metadata, path.getParent(), root, lease, cancellation).openCursor();
        } catch (IOException | RuntimeException failure) { lease.close(); throw failure; }
    }

    public static VerifiedRoot verifyRoot(Path bundle, LobbyArtifactInventory.Paged reference,
            LobbyReleaseIdentity release, BundleLease lease, IoCancellation cancellation) throws IOException {
        try {
            cancellation.check();
            if (!lease.key().manifestSha256().equals(release.releaseManifestSha256()))
                throw new IOException("Lobby inventory lease belongs to another sealed release");
            var path = PackagePaths.resolve(bundle, reference.locator());
            var root = verifiedDescriptor(bundle, path, reference, cancellation);
            return new VerifiedRoot(bundle, path.getParent(), root, lease, cancellation);
        } catch (IOException | RuntimeException failure) {
            lease.close();
            throw failure;
        }
    }

    private static Root verifiedDescriptor(Path bundle, Path path, LobbyArtifactInventory.Paged reference,
            IoCancellation cancellation) throws IOException {
        var root = decode(path, bundle, reference.rootSha256(), ROOT_BYTES, Root.class,
            Set.of("format", "pages", "firstSha256", "contentSha256", "entries", "totalBytes", "pinnedNavigation", "cartography"), cancellation);
        if (!root.contentSha256().equals(reference.contentSha256()) || root.entries() != reference.entries()
                || root.totalBytes() != reference.totalBytes() || root.pinnedNavigation() != reference.pinnedNavigation()
                || !java.util.Objects.equals(root.cartography(), reference.cartography()))
            throw new IOException("Lobby inventory root differs from its authenticated reference");
        return root;
    }

    public static final class VerifiedRoot implements AutoCloseable {
        private final Path bundle, directory;
        private final Root root;
        private final SpatialArtifactPins.Pin lease;
        private final IoCancellation cancellation;
        private boolean opened;
        private volatile boolean closed;

        private VerifiedRoot(Path bundle, Path directory, Root root, SpatialArtifactPins.Pin lease, IoCancellation cancellation) {
            this.bundle = bundle;
            this.directory = directory;
            this.root = root;
            this.lease = lease;
            this.cancellation = cancellation;
        }

        public synchronized LobbyArtifactInventory.Cursor openCursor() throws IOException {
            if (opened || closed) throw new IOException("Lobby inventory root has no available cursor");
            opened = true;
            try { return new Cursor(this); }
            catch (IOException | RuntimeException failure) { close(); throw failure; }
        }

        @Override public synchronized void close() {
            if (closed) return;
            closed = true;
            lease.close();
        }
    }

    private static final class Cursor implements LobbyArtifactInventory.Cursor {
        private final VerifiedRoot owner;
        private final SortedPathInventory folded;
        private final MessageDigest content = PackageHashes.sha256Digest();
        private Page page;
        private int index;
        private long ordinal, entries, bytes;
        private String next, previous;
        private boolean source, receipt, cartography, complete, closed;

        Cursor(VerifiedRoot owner) throws IOException {
            this.owner = owner;
            next = owner.root.firstSha256();
            folded = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, owner.cancellation::check);
        }

        @Override public LobbyRelease.Artifact next() throws IOException {
            if (closed || owner.closed) throw new IOException("Lobby inventory cursor is closed");
            if (complete) return null;
            try {
                owner.cancellation.check();
                if (page == null || index == page.rows().size()) {
                    if (next == null) { finish(); complete = true; return null; }
                    if (ordinal >= owner.root.pages()) throw new IOException("Lobby inventory has excess pages");
                    page = decode(owner.directory.resolve("pages").resolve(next + ".json"), owner.bundle,
                        next, PAGE_BYTES, Page.class, Set.of("ordinal", "rows", "nextSha256"), owner.cancellation);
                    if (page.ordinal() != ordinal) throw new IOException("Lobby inventory page ordinal differs");
                    ordinal = Math.incrementExact(ordinal);
                    next = page.nextSha256();
                    index = 0;
                }
                var row = page.rows().get(index++);
                if (row.path().equals("inventory") || row.path().startsWith("inventory/"))
                    throw new IOException("Lobby payload overlaps its inventory metadata");
                if (previous != null && previous.compareTo(row.path()) >= 0) throw new IOException("Lobby inventory rows are not strictly ordered");
                previous = row.path();
                folded.add(row.path());
                updateContent(content, row);
                entries = Math.incrementExact(entries);
                bytes = Math.addExact(bytes, row.length());
                if (entries > owner.root.entries() || bytes > owner.root.totalBytes()) throw new IOException("Lobby inventory exceeds declared totals");
                source |= row.path().equals(PackageManifest.PINNED_SOURCE_PATH);
                receipt |= row.path().equals(PackageManifest.NAVIGATION_RECEIPT_PATH);
                cartography |= row.equals(owner.root.cartography());
                return row;
            } catch (IOException | RuntimeException failure) {
                try { close(); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        }

        private void finish() throws IOException {
            var root = owner.root;
            if (ordinal != root.pages() || entries != root.entries() || bytes != root.totalBytes()
                    || !HexFormat.of().formatHex(content.digest()).equals(root.contentSha256())
                    || source != receipt || source != root.pinnedNavigation()
                    || root.cartography() != null && !cartography)
                throw new IOException("Lobby inventory totals, content digest or capabilities differ");
            try (var names = folded.finish()) {
                while (names.next() != null) owner.cancellation.check();
            }
            verifyMetadata(owner);
        }

        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            try { folded.close(); } finally { owner.close(); }
        }
    }

    static void updateContent(MessageDigest digest, LobbyRelease.Artifact row) {
        byte[] path = row.path().getBytes(StandardCharsets.UTF_8);
        digest.update(ByteBuffer.allocate(Integer.BYTES).putInt(path.length).array());
        digest.update(path);
        digest.update(ByteBuffer.allocate(Long.BYTES).putLong(row.length()).array());
        digest.update(HexFormat.of().parseHex(row.sha256()));
    }

    private static void verifyMetadata(VerifiedRoot owner) throws IOException {
        try (var files = Files.newDirectoryStream(owner.directory)) {
            for (var file : files) {
                owner.cancellation.check();
                var name = file.getFileName().toString();
                if (!name.equals("root.json") && !name.equals("pages")) throw new IOException("Undeclared lobby inventory metadata");
            }
        }
        long pages = 0;
        try (var files = Files.newDirectoryStream(owner.directory.resolve("pages"))) {
            for (var file : files) {
                owner.cancellation.check();
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                        || !file.getFileName().toString().matches("[a-f0-9]{64}\\.json")) throw new IOException("Invalid lobby inventory metadata member");
                pages = Math.incrementExact(pages);
                if (pages > owner.root.pages()) throw new IOException("Undeclared lobby inventory page");
            }
        }
        if (pages != owner.root.pages()) throw new IOException("Lobby inventory page count differs");
    }

    private static <T> T decode(Path file, Path bundle, String hash, int limit, Class<T> type,
            Set<String> fields, IoCancellation cancellation) throws IOException {
        cancellation.check();
        if (!file.toAbsolutePath().normalize().startsWith(bundle.toAbsolutePath().normalize())
                || !file.toRealPath().equals(file.toAbsolutePath().normalize())
                || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Invalid lobby inventory metadata path");
        byte[] bytes;
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) { bytes = input.readNBytes(limit + 1); }
        if (bytes.length > limit || !PackageHashes.sha256(bytes).equals(hash)) throw new IOException("Lobby inventory metadata digest or size differs");
        var object = StrictJson.parse(bytes);
        if (!fields.containsAll(object.keySet())) throw new IOException("Unknown lobby inventory metadata field");
        try {
            if (type == Root.class) {
                var navigation = object.get("pinnedNavigation");
                if (navigation == null || !navigation.isJsonPrimitive() || !navigation.getAsJsonPrimitive().isBoolean())
                    throw new IOException("Invalid lobby inventory capability");
                var archive = object.get("cartography");
                var artifact = archive == null || archive.isJsonNull() ? null
                    : StrictJson.decode(archive.getAsJsonObject(), LobbyRelease.Artifact.class);
                long format = StrictJson.integer(object, "format");
                if (format != 1) throw new IOException("Unsupported lobby inventory format");
                return type.cast(new Root(1, StrictJson.integer(object, "pages"), text(object, "firstSha256"),
                    text(object, "contentSha256"), StrictJson.integer(object, "entries"), StrictJson.integer(object, "totalBytes"),
                    navigation.getAsBoolean(), artifact));
            }
            var values = object.get("rows");
            if (values == null || !values.isJsonArray() || values.getAsJsonArray().size() > PAGE_ENTRIES)
                throw new IOException("Invalid lobby inventory page rows");
            var rows = new java.util.ArrayList<LobbyRelease.Artifact>();
            for (var value : values.getAsJsonArray()) rows.add(StrictJson.decode(value.getAsJsonObject(), LobbyRelease.Artifact.class));
            var next = object.get("nextSha256");
            return type.cast(new Page(StrictJson.integer(object, "ordinal"), rows,
                next == null || next.isJsonNull() ? null : text(object, "nextSha256")));
        } catch (RuntimeException invalid) { throw new IOException("Invalid lobby inventory metadata", invalid); }
    }

    private static String text(com.google.gson.JsonObject object, String name) throws IOException {
        var value = object.get(name);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new IOException("Invalid lobby inventory text: " + name);
        return value.getAsString();
    }
}
