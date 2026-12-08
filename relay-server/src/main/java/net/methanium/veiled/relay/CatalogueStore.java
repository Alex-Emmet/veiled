package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.catalogue.archive.PackageArchive;
import net.methanium.veiled.hosting.catalogue.archive.CartographyPreviewPages;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.CatalogueIndexLimits;
import net.methanium.veiled.hosting.catalogue.json.MapFamilyJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.json.VersionedCatalogueJson;
import net.methanium.veiled.hosting.catalogue.panorama.PanoramaManifestCodec;
import net.methanium.veiled.hosting.catalogue.release.IndexedMapRelease;
import net.methanium.veiled.hosting.catalogue.release.MapFamily;
import net.methanium.veiled.hosting.catalogue.release.MapFamilyKey;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.*;

import static net.methanium.veiled.relay.CatalogueDatabase.query;

public final class CatalogueStore {
    private final Path root;
    private final PackageLimits limits = PackageLimits.deployment();

    public CatalogueStore(Path root) { this.root = root.toAbsolutePath().normalize(); }

    private List<MapFamily> legacyFamilies() throws IOException {
        Path index = root.resolve("families.json");
        return Files.exists(index) ? MapFamilyJson.decode(StrictJson.read(index, CatalogueIndexLimits.INDEX_BYTES)) : List.of();
    }

    private List<MapRelease> legacyReleases() throws IOException {
        Path directory = root.resolve("releases");
        if (!Files.isDirectory(directory)) return List.of();
        var result = new ArrayList<MapRelease>();
        try (var paths = Files.newDirectoryStream(directory, "*.json")) {
            for (Path path : paths) {
                if (!path.getFileName().toString().matches("[a-z0-9_-]+\\.json")) continue;
                if (result.size() == CatalogueIndexLimits.RELEASE_COUNT) throw new IOException("Catalogue count limit");
                var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(path, CatalogueIndexLimits.RELEASE_BYTES));
                if (!path.getFileName().toString().equals(release.releaseId() + ".json")) throw new IOException("Release identity mismatch");
                result.add(release);
            }
        }
        return List.copyOf(result);
    }

    public Path object(String kind, String identity) {
        return switch (kind) {
            case "map-releases" -> root.resolve("releases").resolve(PackagePaths.requireId(identity) + ".json");
            case "map-packages" -> root.resolve("packages").resolve(PackagePaths.requireHash(identity));
            case "map-previews" -> root.resolve("previews").resolve(PackagePaths.requireHash(identity));
            case "map-preview-archives" -> root.resolve("preview-archives").resolve(PackagePaths.requireHash(identity));
            case "map-media" -> root.resolve("media").resolve(PackagePaths.requireHash(identity));
            default -> throw new IllegalArgumentException("Unknown catalogue object");
        };
    }

    byte[] previewPage(String identity, int block) throws IOException {
        Path tree = previewTree(identity);
        Path descriptor = object("map-previews", identity);
        if (!Files.isRegularFile(tree, LinkOption.NOFOLLOW_LINKS)
                || !Files.isRegularFile(descriptor, LinkOption.NOFOLLOW_LINKS)) return null;
        byte[] bytes = CatalogueGeneration.readBounded(descriptor, CartographyPreviewPages.ROOT_BYTES);
        if (!PackageHashes.sha256(bytes).equals(identity)) throw new IOException("Catalogue preview root digest differs");
        var preview = CartographyPreviewPages.decode(bytes);
        if (block < 0 || (long) block * CartographyPreviewPages.BLOCK_BYTES >= preview.archive().bytes()) return null;
        return CartographyPreviewPages.response(object("map-preview-archives", preview.archive().sha256()), tree, preview, block);
    }

    private Path previewTree(String identity) {
        return root.resolve("preview-page-indexes").resolve(PackagePaths.requireHash(identity));
    }

    /** Operator operation. Publisher access is the service account's filesystem permission. */
    public void importRelease(Path directory) throws IOException {
        importRelease(directory, "operator", null, null);
    }
    public void importRelease(Path directory, String publisherId, String versionLabel, Boolean preferred) throws IOException {
        try (var lock = publisherLock(true)) {
            importLocked(directory, publisherId, versionLabel, preferred);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Invalid catalogue publication", invalid);
        }
    }

    private void importLocked(Path directory, String publisherId, String versionLabel, Boolean preferred) throws IOException {
        var release = VersionedCatalogueJson.decodeRelease(StrictJson.read(directory.resolve("release.json"), CatalogueIndexLimits.RELEASE_BYTES));
        String archiveName = PackageArchive.filename(release);
        Path source = directory.resolve(archiveName);
        long archiveBytes = Files.size(source);
        if (archiveBytes != release.archiveBytes() || archiveBytes > limits.maximumArchiveBytes()) {
            throw new IOException("Package source size exceeds admission or differs from its release");
        }
        long expandedBytes = PackageArchive.expandedBytes(source, limits);
        try (var reservation = PackageScratch.reserve(root, Math.addExact(archiveBytes, expandedBytes));
                var scratch = PackageScratch.track(root)) {
            importWithScratch(source, release, publisherId, versionLabel, preferred, expandedBytes, reservation, scratch);
        }
    }

    private void importWithScratch(Path source, MapRelease release, String publisherId, String versionLabel, Boolean preferred,
            long expandedBytes, PackageScratch reservation, PackageScratch scratch) throws IOException {
        String active = activationId();
        Path previous = active == null ? null : database(active);
        if (active == null ? hasLegacyIndex() : !Files.isRegularFile(databaseFile(previous))) {
            throw new IOException("Legacy catalogue requires catalogue migrate before import");
        }
        if (previous != null) snapshot(active);

        Path staging = Files.createTempDirectory(root, ".import-");
        try {
            Path archive = staging.resolve(source.getFileName());
            reservation.copy(source, archive, release.archiveBytes(), CatalogueStore::checkInterrupted);
            if (PackageArchive.expandedBytes(archive, limits) != expandedBytes)
                throw new IOException("Package expansion changed during import");
            Path payload = Files.createDirectory(staging.resolve("validated"));
            var manifest = PackageArchive.extract(archive, payload, release, limits, () -> false, ignored -> {}, reservation);
            if (manifest.panorama() != null) {
                var descriptor = manifest.panorama();
                var media = PanoramaManifestCodec.decode(Files.readAllBytes(payload.resolve(descriptor.manifest().path())));
                for (var face : media.faces())
                    putImmutable(payload.resolve(descriptor.root() + face.path()), object("map-media", face.sha256()), scratch);
                putImmutable(payload.resolve(descriptor.manifest().path()), object("map-media", descriptor.reference().contentDigest()), scratch);
            }
            if (release.preview() != null) {
                if (manifest.preview() == null) throw new IOException("Missing preview metadata");
                Path previewFile = payload.resolve(release.preview().path());
                String previewId = release.preview().sha256();
                if (manifest.preview().paged()) {
                    var preview = CartographyPreviewPages.read(previewFile);
                    Path definition = payload.resolve(manifest.definitionPath());
                    putImmutable(preview.archive().path(definition.getParent()),
                        object("map-preview-archives", preview.archive().sha256()), scratch);
                    putImmutable(payload.resolve(CartographyPreviewPages.TREE_PATH), previewTree(previewId), scratch);
                }
                putImmutable(previewFile, object("map-previews", previewId), scratch);
            }
            putImmutable(archive, object("map-packages", release.selection().archiveSha256()), scratch);
            UUID catalogueId = catalogueId(staging, scratch);
            var key = new MapFamilyKey(catalogueId, publisherId, release.selection().mapId());
            Path candidate = staging.resolve("catalogue");
            if (previous != null) {
                scratch.copy(databaseFile(previous), databaseFile(candidate), CatalogueStore::checkInterrupted,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
            }
            byte[] descriptorBytes;
            try (var db = CatalogueDatabase.open(candidate, false, previous != null)) {
                if (previous == null) CatalogueDatabase.create(db);
                db.setAutoCommit(false);
                descriptorBytes = publishRelease(db, key, release, versionLabel, preferred, expandedBytes);
                db.commit();
            } catch (SQLException failure) {
                throw new IOException("Could not index catalogue release", failure);
            }

            if (active == null) {
                Path baseline = staging.resolve("empty");
                try (var db = CatalogueDatabase.open(baseline, false, false)) {
                    CatalogueDatabase.create(db);
                } catch (SQLException failure) {
                    throw new IOException("Could not initialize catalogue generation", failure);
                }
                activateDatabase(staging, baseline, scratch);
            }
            Path descriptor = staging.resolve("release.json");
            scratch.write(descriptor, descriptorBytes);
            putImmutable(descriptor, object("map-releases", release.releaseId()), scratch);
            activateDatabase(staging, candidate, scratch);
        } finally {
            deleteTree(staging);
        }
    }

    private static byte[] publishRelease(Connection db, MapFamilyKey key, MapRelease release, String label,
            Boolean preferred, long expandedBytes) throws SQLException, IOException {
        Long family = null;
        try (var select = query(db, "SELECT family_id FROM families WHERE family_key = ?", StrictJson.GSON.toJson(key));
                var row = select.executeQuery()) {
            if (row.next()) family = row.getLong(1);
        }
        if (family == null) family = CatalogueDatabase.addFamily(db, key, release.displayName());

        IndexedMapRelease old = null;
        byte[] descriptor = null;
        try (var select = query(db, "SELECT * FROM releases WHERE release_id = ?", release.releaseId());
                var row = select.executeQuery()) {
            if (row.next()) {
                descriptor = row.getBytes("descriptor");
                if (!release.equals(CatalogueDatabase.descriptor(descriptor)))
                    throw new IOException("Immutable catalogue release identity conflict");
                long owner = row.getLong("family_id");
                if (!row.wasNull()) {
                    if (owner != family) throw new IOException("Catalogue release already belongs to another family");
                    old = CatalogueDatabase.indexed(row);
                }
            }
        }

        if (descriptor == null) {
            descriptor = CatalogueIndexEncoding.release(release);
            CatalogueDatabase.addRelease(db, release, descriptor);
        }
        long sequence;
        if (old == null) {
            try (var select = query(db, "SELECT sequence_no FROM releases WHERE family_id = ? ORDER BY family_id DESC, sequence_no DESC LIMIT 1", family);
                    var row = select.executeQuery()) {
                sequence = row.next() ? Math.incrementExact(row.getLong(1)) : 1;
            }
        } else {
            sequence = old.publicationSequence();
            expandedBytes = old.expandedBytes();
        }
        if (Boolean.TRUE.equals(preferred)) {
            try (var update = query(db, """
                    UPDATE releases SET preferred = FALSE
                    WHERE family_id = ? AND compatibility = ? AND preferred = TRUE AND release_id <> ?
                    """, family, CatalogueDatabase.compatibilityKey(release.compatibility()), release.releaseId())) {
                update.executeUpdate();
            }
        }
        var indexed = new IndexedMapRelease(release, label != null ? label : old == null ? "Release " + sequence : old.versionLabel(),
            sequence, preferred != null ? preferred : old != null && old.preferred(), expandedBytes);
        CatalogueDatabase.indexRelease(db, family, indexed);
        try (var update = query(db, "UPDATE families SET display_name = ? WHERE family_id = ?", release.displayName(), family)) {
            update.executeUpdate();
        }
        return descriptor;
    }

    public void migrateLegacy() throws IOException {
        try (var lock = publisherLock(true)) {
            String active = activationId();
            if (active != null && Files.isRegularFile(databaseFile(database(active)))) {
                snapshot(active);
                return;
            }
            var legacy = active == null ? null : CatalogueGeneration.read(
                root.resolve("generations").resolve(active + ".manifest"), active);
            var families = legacy == null ? legacyFamilies() : legacy.families(root);
            var releases = legacy == null ? legacyReleases() : legacy.releases(root);
            Path staging = Files.createTempDirectory(root, ".migrate-");
            try (var scratch = PackageScratch.track(root)) {
                Path identity = root.resolve("catalogue-id");
                if (!Files.exists(identity) && !families.isEmpty()) {
                    UUID id = families.getFirst().key().catalogueId();
                    if (families.stream().anyMatch(family -> !family.key().catalogueId().equals(id))) {
                        throw new IOException("Missing catalogue-id for multiple legacy catalogue identities");
                    }
                    writeCatalogueId(staging, scratch, identity, id);
                }
                Path candidate = staging.resolve("catalogue");
                try (var db = CatalogueDatabase.open(candidate, false, false)) {
                    CatalogueDatabase.create(db);
                    db.setAutoCommit(false);
                    for (var release : releases) {
                        var descriptor = CatalogueGeneration.readBounded(object("map-releases", release.releaseId()), CatalogueIndexLimits.RELEASE_BYTES);
                        if (!release.equals(CatalogueDatabase.descriptor(descriptor)))
                            throw new IOException("Catalogue descriptor differs from generation");
                        CatalogueDatabase.addRelease(db, release, descriptor);
                    }
                    for (var family : families) {
                        long id = CatalogueDatabase.addFamily(db, family.key(), family.displayName());
                        for (var indexed : family.releases()) {
                            try (var select = query(db, "SELECT descriptor, family_id FROM releases WHERE release_id = ?", indexed.release().releaseId());
                                    var row = select.executeQuery()) {
                                if (!row.next() || row.getObject("family_id") != null
                                        || !indexed.release().equals(CatalogueDatabase.descriptor(row.getBytes("descriptor")))) {
                                    throw new IOException("Inconsistent legacy family release");
                                }
                            }
                            CatalogueDatabase.indexRelease(db, id, indexed);
                        }
                    }
                    db.commit();
                }
                activateDatabase(staging, candidate, scratch);
            } finally {
                deleteTree(staging);
            }
        } catch (SQLException | IllegalArgumentException failure) {
            throw new IOException("Could not migrate catalogue", failure);
        }
    }

    CatalogueFileLock publisherLock(boolean wait) throws IOException {
        return CatalogueFileLock.acquire(root.resolve(".publisher.lock"), wait, "Catalogue publisher is busy");
    }

    CatalogueFileLock readPublisherLock() throws IOException {
        return CatalogueFileLock.read(root.resolve(".publisher.lock"), "Catalogue publisher is busy");
    }

    CatalogueFileLock useGate() throws IOException {
        return CatalogueFileLock.acquire(root.resolve(".catalogue-use.lock"), false, "Catalogue is already in use");
    }

    Path generationLock(String identity) throws IOException {
        Path directory = root.resolve(".generation-leases");
        if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) Files.createDirectories(directory);
        if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)) {
            throw new IOException("Catalogue generation leases must use a real directory");
        }
        return directory.resolve(PackagePaths.requireHash(identity) + ".lock");
    }

    CatalogueGenerationLease leaseGeneration(String identity) throws IOException {
        return CatalogueGenerationLease.read(generationLock(identity));
    }

    CatalogueRetention.Report collectRetiredGenerations(Set<String> rollback, boolean apply) throws IOException {
        return collectRetiredGenerations(rollback, apply, false);
    }

    CatalogueRetention.Report collectRetiredGenerations(Set<String> rollback, boolean apply, boolean online) throws IOException {
        try (var use = online ? null : useGate(); var publisher = publisherLock(false)) {
            var plan = CatalogueRetention.plan(this, rollback);
            return CatalogueRetention.execute(this, plan, apply ? Files::delete : null, online);
        }
    }

    private UUID catalogueId(Path staging, PackageScratch scratch) throws IOException {
        Path identity = root.resolve("catalogue-id");
        if (Files.exists(identity)) {
            return UUID.fromString(new String(CatalogueGeneration.readBounded(identity, 37), StandardCharsets.US_ASCII).strip());
        }
        UUID id = UUID.randomUUID();
        writeCatalogueId(staging, scratch, identity, id);
        return id;
    }

    private static void writeCatalogueId(Path staging, PackageScratch scratch, Path identity, UUID id) throws IOException {
        Path staged = staging.resolve("catalogue-id");
        scratch.write(staged, id.toString().getBytes(StandardCharsets.US_ASCII));
        putImmutable(staged, identity, scratch);
    }

    private boolean hasLegacyIndex() throws IOException {
        if (Files.exists(root.resolve("families.json"))) return true;
        Path releases = root.resolve("releases");
        if (!Files.isDirectory(releases)) return false;
        try (var paths = Files.list(releases)) {
            return paths.anyMatch(path -> path.getFileName().toString().endsWith(".json"));
        }
    }

    String activationId() throws IOException {
        Path pointer = root.resolve("active-generation");
        if (!Files.exists(pointer)) return null;
        return PackagePaths.requireHash(new String(CatalogueGeneration.readBounded(pointer, 65), StandardCharsets.US_ASCII).strip());
    }

    CatalogueSnapshot snapshot(String identity) throws IOException {
        if (identity == null) {
            if (hasLegacyIndex()) throw new IOException("Legacy catalogue requires catalogue migrate");
            return new CatalogueSnapshot(null, null);
        }
        Path database = database(identity);
        Path file = databaseFile(database);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing indexed catalogue generation " + identity);
        if (!PackageHashes.sha256(file).equals(identity)) throw new IOException("Catalogue database digest mismatch");
        return new CatalogueSnapshot(database, identity);
    }

    private Path database(String identity) {
        return generationDirectory().resolve(PackagePaths.requireHash(identity));
    }

    Path generationDirectory() { return root.resolve("generations"); }

    Path generationFile(String identity) { return databaseFile(database(identity)); }

    private static Path databaseFile(Path database) {
        return database.resolveSibling(database.getFileName() + ".mv.db");
    }

    private void activateDatabase(Path staging, Path database, PackageScratch scratch) throws IOException {
        Path file = databaseFile(database);
        String identity = PackageHashes.sha256(file);
        new CatalogueSnapshot(database, identity);
        Path target = databaseFile(database(identity));
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) {
            if (!PackageHashes.sha256(target).equals(identity)) throw new IOException("Catalogue database digest mismatch");
        } else {
            publish(file, target);
        }
        Path pointer = staging.resolve("active-generation");
        scratch.write(pointer, (identity + "\n").getBytes(StandardCharsets.US_ASCII));
        publish(pointer, root.resolve("active-generation"));
    }

    private static void publish(Path source, Path target) throws IOException {
        try (var file = FileChannel.open(source, StandardOpenOption.WRITE)) { file.force(true); }
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        try (var file = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { file.force(true); }
    }

    private static void checkInterrupted() throws IOException {
        if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Package import interrupted");
    }

    private static void putImmutable(Path source, Path target, PackageScratch scratch) throws IOException {
        Files.createDirectories(target.getParent());
        if (Files.exists(target)) {
            if (Files.mismatch(source, target) != -1) throw new IOException("Immutable catalogue object conflict");
            return;
        }
        Path temporary = Files.createTempFile(target.getParent(), ".object-", ".part");
        try {
            scratch.copy(source, temporary, CatalogueStore::checkInterrupted, StandardOpenOption.WRITE);
            try (var channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) { channel.force(true); }
            Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            try (var channel = FileChannel.open(target.getParent(), StandardOpenOption.READ)) { channel.force(true); }
        } finally { Files.deleteIfExists(temporary); }
    }

    private static void deleteTree(Path root) throws IOException {
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}
