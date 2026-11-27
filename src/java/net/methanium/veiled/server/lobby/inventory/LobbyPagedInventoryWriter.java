package net.methanium.veiled.server.lobby.inventory;

import static net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader.PAGE_BYTES;
import static net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader.PAGE_ENTRIES;
import static net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader.ROOT_BYTES;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyRelease;

public final class LobbyPagedInventoryWriter {
    private LobbyPagedInventoryWriter() {}

    public static LobbyArtifactInventory.Paged stage(Path bundle, LobbyArtifactInventory.Cursor rows,
            boolean pinnedNavigation, LobbyRelease.Artifact cartography, IoCancellation cancellation) throws IOException {
        Path spool = Files.createTempDirectory("veiled-lobby-release-inventory-");
        try (var scratch = PackageScratch.track(spool);
                var folded = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check)) {
            var content = PackageHashes.sha256Digest();
            var page = new ArrayList<LobbyRelease.Artifact>(PAGE_ENTRIES);
            long entries = 0, bytes = 0, pages = 0;
            int pageBytes = 256;
            boolean source = false, receipt = false, archive = false;
            String previous = null;
            for (LobbyRelease.Artifact row; (row = rows.next()) != null;) {
                cancellation.check();
                if (previous != null && previous.compareTo(row.path()) >= 0
                        || row.path().equals("inventory") || row.path().startsWith("inventory/"))
                    throw new IOException("Invalid ordered lobby artifact inventory");
                previous = row.path();
                folded.add(row.path());
                LobbyArtifactInventoryReader.updateContent(content, row);
                entries = Math.incrementExact(entries);
                bytes = Math.addExact(bytes, row.length());
                source |= row.path().equals(PackageManifest.PINNED_SOURCE_PATH);
                receipt |= row.path().equals(PackageManifest.NAVIGATION_RECEIPT_PATH);
                archive |= row.equals(cartography);
                int rowBytes = StrictJson.GSON.toJson(row).getBytes(StandardCharsets.UTF_8).length + 1;
                if (rowBytes > PAGE_BYTES - 256) throw new IOException("Lobby inventory row exceeds its page allowance");
                if (!page.isEmpty() && (page.size() == PAGE_ENTRIES || pageBytes + rowBytes > PAGE_BYTES)) {
                    write(scratch, spool.resolve(pages + ".unlinked"), new LobbyArtifactInventoryReader.Page(pages, page, null), PAGE_BYTES);
                    pages = Math.incrementExact(pages);
                    page.clear();
                    pageBytes = 256;
                }
                page.add(row);
                pageBytes += rowBytes;
            }
            if (!page.isEmpty()) {
                write(scratch, spool.resolve(pages + ".unlinked"), new LobbyArtifactInventoryReader.Page(pages, page, null), PAGE_BYTES);
                pages = Math.incrementExact(pages);
            }
            if (entries == 0 || source != receipt || source != pinnedNavigation || cartography != null && !archive)
                throw new IOException("Lobby artifact inventory capability facts differ");
            try (var checked = folded.finish()) {
                while (checked.next() != null) cancellation.check();
            }
            String next = null;
            for (long ordinal = pages; ordinal-- > 0;) {
                cancellation.check();
                var unlinked = StrictJson.GSON.fromJson(Files.readString(spool.resolve(ordinal + ".unlinked")),
                    LobbyArtifactInventoryReader.Page.class);
                Path linked = spool.resolve(ordinal + ".linked");
                write(scratch, linked, new LobbyArtifactInventoryReader.Page(ordinal, unlinked.rows(), next), PAGE_BYTES);
                next = PackageHashes.sha256(linked);
            }
            String contentHash = HexFormat.of().formatHex(content.digest());
            var root = new LobbyArtifactInventoryReader.Root(1, pages, next, contentHash, entries, bytes,
                pinnedNavigation, cartography);
            Path rootFile = spool.resolve("root.json");
            write(scratch, rootFile, root, ROOT_BYTES);
            String rootHash = PackageHashes.sha256(rootFile);
            var reference = new LobbyArtifactInventory.Paged(1, "inventory/" + rootHash + "/root.json", rootHash,
                contentHash, entries, bytes, pinnedNavigation, cartography);
            Path metadata = bundle.resolve("inventory");
            DurableFiles.createDirectories(metadata);
            if (!metadata.toRealPath().equals(metadata.toAbsolutePath().normalize())) throw new IOException("Invalid lobby metadata directory");
            Path destination = metadata.resolve(rootHash);
            if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                try (var verified = LobbyArtifactInventoryReader.open(bundle, reference, () -> {}, cancellation)) {
                    while (verified.next() != null) cancellation.check();
                }
                return reference;
            }
            Path staging = Files.createTempDirectory(metadata, ".staging-");
            try {
                Path installedPages = Files.createDirectory(staging.resolve("pages"));
                try (var installed = PackageScratch.track(staging)) {
                    for (long ordinal = 0; ordinal < pages; ordinal++) {
                        cancellation.check();
                        Path linked = spool.resolve(ordinal + ".linked");
                        String hash = PackageHashes.sha256(linked);
                        install(linked, installedPages.resolve(hash + ".json"), installed, cancellation);
                    }
                    DurableFiles.forceDirectory(installedPages);
                    install(rootFile, staging.resolve("root.json"), installed, cancellation);
                }
                DurableFiles.forceDirectory(staging);
                cancellation.check();
                Files.move(staging, destination, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                DurableFiles.forceDirectory(metadata);
                return reference;
            } catch (IOException | RuntimeException failure) {
                try { FileTreeOps.deleteTree(staging); }
                catch (IOException cleanup) { failure.addSuppressed(cleanup); }
                throw failure;
            }
        } catch (ArithmeticException overflow) {
            throw new IOException("Lobby inventory accounting overflow", overflow);
        } finally {
            FileTreeOps.deleteTree(spool);
        }
    }

    private static void write(PackageScratch scratch, Path file, Object value, int limit) throws IOException {
        byte[] bytes = StrictJson.GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
        if (bytes.length > limit) throw new IOException("Lobby inventory metadata exceeds its page allowance");
        scratch.write(file, bytes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
    }

    private static void install(Path source, Path destination, PackageScratch scratch, IoCancellation cancellation) throws IOException {
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing staged lobby inventory metadata");
        scratch.copy(source, destination, cancellation::check);
        DurableFiles.forceFile(destination);
        if (Files.size(source) != Files.size(destination) || !PackageHashes.sha256(source).equals(PackageHashes.sha256(destination)))
            throw new IOException("Lobby inventory metadata changed during installation");
    }
}
