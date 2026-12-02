package net.methanium.veiled.server.lobby.inventory;

import net.methanium.veiled.server.lobby.LobbyRelease;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.bootstrap.VerifiedLobbyBundle;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class LobbyArtifactInventoryReaderTest {
    @TempDir Path directory;
    private static final String HASH = "0".repeat(64);
    private static final LobbyReleaseIdentity RELEASE = new LobbyReleaseIdentity("test", "test", 1, 1, HASH);

    private static final class Lease implements VerifiedLobbyBundle.BundleLease {
        boolean closed;
        @Override public VerifiedLobbyBundle.BundleKey key() { return new VerifiedLobbyBundle.BundleKey(new UUID(0, 1), HASH); }
        @Override public void close() { closed = true; }
    }

    @Test void authenticatesRowsAcrossPagePartitionsWithoutChangingSemanticIdentity() throws IOException {
        var a = new LobbyRelease.Artifact("a.bin", 2, HASH);
        var b = new LobbyRelease.Artifact("b.bin", 3, HASH);
        var one = inventory(directory.resolve("one"), List.of(List.of(a, b)));
        var two = inventory(directory.resolve("two"), List.of(List.of(a), List.of(b)));
        assertEquals(one.contentSha256(), two.contentSha256());
        assertNotEquals(one.rootSha256(), two.rootSha256());
        var lease = new Lease();
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory.resolve("two"), two, RELEASE, lease, new IoCancellation());
                var cursor = root.openCursor()) {
            assertEquals(a, cursor.next());
            assertEquals(b, cursor.next());
            assertNull(cursor.next());
        }
        assertTrue(lease.closed);
    }

    @Test void rejectsMissingCorruptAndUndeclaredPages() throws IOException {
        var reference = inventory(directory, List.of(List.of(new LobbyRelease.Artifact("a.bin", 2, HASH))));
        var metadata = directory.resolve(reference.locator()).getParent();
        var page = Files.list(metadata.resolve("pages"));
        Path member;
        try (page) { member = page.findFirst().orElseThrow(); }
        Files.writeString(member, "corrupt");
        var lease = new Lease();
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory, reference, RELEASE, lease, new IoCancellation());
                var cursor = root.openCursor()) {
            assertThrows(IOException.class, cursor::next);
        }
        assertTrue(lease.closed);

        Files.delete(member);
        lease = new Lease();
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory, reference, RELEASE, lease, new IoCancellation());
                var cursor = root.openCursor()) {
            assertThrows(IOException.class, cursor::next);
        }
        assertTrue(lease.closed);

        var other = directory.resolve("extra");
        reference = inventory(other, List.of(List.of(new LobbyRelease.Artifact("a.bin", 2, HASH))));
        Files.writeString(other.resolve(reference.locator()).getParent().resolve("unexpected"), "extra");
        try (var root = LobbyArtifactInventoryReader.verifyRoot(other, reference, RELEASE, new Lease(), new IoCancellation());
                var cursor = root.openCursor()) {
            assertNotNull(cursor.next());
            assertThrows(IOException.class, cursor::next);
        }
    }

    @Test void rejectsCaseCollisionsAndUntrueCapabilityFacts() throws IOException {
        var reference = inventory(directory, List.of(List.of(new LobbyRelease.Artifact("A.bin", 1, HASH)),
            List.of(new LobbyRelease.Artifact("a.bin", 1, HASH))));
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory, reference, RELEASE, new Lease(), new IoCancellation());
                var cursor = root.openCursor()) {
            assertNotNull(cursor.next());
            assertThrows(IOException.class, cursor::next);
        }
        var claimed = new LobbyArtifactInventory.Paged(reference.format(), reference.locator(), reference.rootSha256(),
            reference.contentSha256(), reference.entries(), reference.totalBytes(), true, null);
        var lease = new Lease();
        assertThrows(IOException.class, () -> LobbyArtifactInventoryReader.verifyRoot(directory, claimed, RELEASE, lease, new IoCancellation()));
        assertTrue(lease.closed);
    }

    @Test void streamsAnInventoryLargerThanTheHistoricalDocumentAllowance() throws IOException {
        int count = 40_000;
        var rows = new LobbyArtifactInventory.Cursor() {
            private int index;
            @Override public LobbyRelease.Artifact next() {
                return index == count ? null : new LobbyRelease.Artifact(
                    String.format(java.util.Locale.ROOT, "data/%05d/", index++) + ("a".repeat(120) + "/").repeat(3) + "a".repeat(100), 1, HASH);
            }
            @Override public void close() {}
        };
        var cancellation = new IoCancellation();
        var reference = LobbyPagedInventoryWriter.stage(directory, rows, false, null, cancellation);
        assertEquals(count, reference.entries());
        assertTrue(Files.size(directory.resolve(reference.locator())) < LobbyArtifactInventoryReader.ROOT_BYTES);
        long encoded = 0;
        try (var files = Files.newDirectoryStream(directory.resolve(reference.locator()).getParent().resolve("pages"))) {
            for (var file : files) {
                long size = Files.size(file);
                assertTrue(size <= LobbyArtifactInventoryReader.PAGE_BYTES);
                encoded = Math.addExact(encoded, size);
            }
        }
        assertTrue(encoded > net.methanium.veiled.server.lobby.LobbyReleaseCodec.MAX_BYTES);
        var lease = new Lease();
        try (var cursor = LobbyArtifactInventoryReader.open(directory, reference, lease, cancellation)) {
            int observed = 0;
            while (cursor.next() != null) observed++;
            assertEquals(count, observed);
            assertFalse(lease.closed);
        }
        assertTrue(lease.closed);
    }

    @Test void stagingWriterStreamsMoreThanOnePageIntoTheAuthenticatedReader() throws IOException {
        var artifacts = java.util.stream.IntStream.range(0, 1_025)
            .mapToObj(index -> new LobbyRelease.Artifact("data/" + String.format(java.util.Locale.ROOT, "%04d.bin", index), index, HASH)).toList();
        LobbyArtifactInventory.Paged reference;
        try (var rows = LobbyArtifactInventoryReader.inline(artifacts, new IoCancellation())) {
            reference = LobbyPagedInventoryWriter.stage(directory, rows, false, null, new IoCancellation());
        }
        assertEquals(1_025, reference.entries());
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory, reference, RELEASE, new Lease(), new IoCancellation());
                var cursor = root.openCursor()) {
            for (var expected : artifacts) assertEquals(expected, cursor.next());
            assertNull(cursor.next());
        }
    }

    @Test void cancellationReleasesTheTransferredLease() throws IOException {
        var reference = inventory(directory, List.of(List.of(new LobbyRelease.Artifact("a.bin", 2, HASH))));
        var cancellation = new IoCancellation();
        var lease = new Lease();
        try (var root = LobbyArtifactInventoryReader.verifyRoot(directory, reference, RELEASE, lease, cancellation);
                var cursor = root.openCursor()) {
            cancellation.request();
            assertThrows(java.util.concurrent.CancellationException.class, cursor::next);
            assertTrue(lease.closed);
        }
    }

    private static LobbyArtifactInventory.Paged inventory(Path bundle, List<List<LobbyRelease.Artifact>> pages) throws IOException {
        var content = PackageHashes.sha256Digest();
        long entries = 0, bytes = 0;
        for (var page : pages) for (var row : page) {
            LobbyArtifactInventoryReader.updateContent(content, row);
            entries++;
            bytes += row.length();
        }
        String digest = java.util.HexFormat.of().formatHex(content.digest());
        var encoded = new java.util.ArrayList<byte[]>();
        String next = null;
        for (int index = pages.size() - 1; index >= 0; index--) {
            byte[] page = StrictJson.GSON.toJson(new LobbyArtifactInventoryReader.Page(index, pages.get(index), next))
                .getBytes(StandardCharsets.UTF_8);
            encoded.add(page);
            next = PackageHashes.sha256(page);
        }
        byte[] root = StrictJson.GSON.toJson(new LobbyArtifactInventoryReader.Root(1, pages.size(), next,
            digest, entries, bytes, false, null)).getBytes(StandardCharsets.UTF_8);
        String rootHash = PackageHashes.sha256(root);
        var metadata = bundle.resolve("inventory").resolve(rootHash);
        Files.createDirectories(metadata.resolve("pages"));
        Files.write(metadata.resolve("root.json"), root);
        for (var page : encoded) Files.write(metadata.resolve("pages").resolve(PackageHashes.sha256(page) + ".json"), page);
        return new LobbyArtifactInventory.Paged(1, "inventory/" + rootHash + "/root.json", rootHash,
            digest, entries, bytes, false, null);
    }
}
