package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.WalkGraphCompiler;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionCompiler;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import net.methanium.veiled.infrastructure.navigation.direction.WalkGraph;
import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;
import net.methanium.veiled.spatial.navigation.InvalidNavigationArtifactException;
import net.minecraft.core.BlockPos;

public final class NavigationArtifactStore {
    private final Path root;
    private final boolean readOnly;
    public NavigationArtifactStore(Path root) { this(root, false); }
    private NavigationArtifactStore(Path root, boolean readOnly) { this.root = root; this.readOnly = readOnly; }
    public static NavigationArtifactStore readOnly(Path root) { return new NavigationArtifactStore(root, true); }
    private void requireWritable() {
        if (readOnly) throw new IllegalStateException("Installed navigation sources are read-only");
    }
    public Path recoveryDirectory(String recoveryId) {
        return ArtifactPaths.recoveryDirectory(root, recoveryId);
    }
    public boolean exists(String template, long revision) { return Files.isRegularFile(path(template, revision)); }
    public java.util.Set<Long> revisions(String template) {
        try { return ArtifactPaths.revisions(root, template); }
        catch (IOException failure) {
            throw new IllegalStateException("Could not enumerate navigation for " + template, failure);
        }
    }
    public boolean hasRevisions(String template) { return !revisions(template).isEmpty(); }

    public boolean hasSupportedFormat(String template, long revision) {
        try { return format(path(template, revision)) == DirectionFile.FORMAT_VERSION; }
        catch (IOException unreadable) { return false; }
    }

    /** The navigation format number, or 0 for a file this version cannot read. */
    public static int format(Path path) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return DirectionFile.format(file);
        }
    }

    public static void requireEncodedRevision(Path path, long revision) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            if (DirectionFile.open(file).header().revision() != revision) throw new InvalidNavigationArtifactException("Navigation revision mismatch");
        }
    }

    public NavigationSourceLease loadSource(String template, long revision, NavigationValidationInput input, Runnable checkpoint,
            AutoCloseable packagePin, Consumer<AutoCloseable> retire) throws IOException {
        return openSource(template, revision, PinnedNavigationIdentity.legacy(input), null, checkpoint, packagePin, retire);
    }

    public NavigationSourceLease loadPublishedSource(String template, long revision, PublishedNavigationInput expected,
            Runnable checkpoint, AutoCloseable packagePin, Consumer<AutoCloseable> retire) throws IOException {
        return openSource(template, revision, expected.identity(), expected.receipt(), checkpoint, packagePin, retire);
    }

    private NavigationSourceLease openSource(String template, long revision, PinnedNavigationIdentity identity, Receipt receipt,
            Runnable checkpoint, AutoCloseable pin, Consumer<AutoCloseable> retire) throws IOException {
        FileChannel file = null;
        try {
            file = FileChannel.open(path(template, revision), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            var metadata = new NavigationMetadata(revision, hash(file, checkpoint), file.size());
            if (receipt != null && (metadata.encodedBytes() != receipt.blob().byteLength()
                    || !metadata.contentHash().equals(receipt.blob().digest().hex())))
                throw new InvalidNavigationArtifactException("Published navigation bytes differ from their receipt");
            var directions = DirectionFile.open(file);
            if (!directions.header().equals(new DirectionFile.Header(revision, identity.pathDigest(), identity.destinationDigest(),
                    identity.compilationFingerprint())))
                throw new InvalidNavigationArtifactException("Navigation was compiled from a different map source. Republish the map.");
            directions.verify(checkpoint);
            return new FileNavigationSource(file, metadata, new NavigationValidationReceipt(metadata.contentHash(), identity), directions, pin);
        } catch (IOException | RuntimeException | Error failure) {
            retire.accept(new NavigationSourceDisposal(file, pin));
            throw failure;
        }
    }

    private static void retireSource(AutoCloseable source) {
        net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
            "Rejected navigation source", CompletableFuture.completedFuture(null), source);
    }

    public NavigationMetadata validate(String template, long revision, NavigationValidationInput input, Runnable checkpoint)
            throws IOException {
        try (var source = loadSource(template, revision, input, checkpoint, null, NavigationArtifactStore::retireSource)) {
            return source.metadata();
        }
    }

    public NavigationMetadata validatePublished(String template, long revision, PublishedNavigationInput input, Runnable checkpoint)
            throws IOException {
        try (var source = loadPublishedSource(template, revision, input, checkpoint, null, NavigationArtifactStore::retireSource)) {
            return source.metadata();
        }
    }

    /** Compiles on the calling thread. {@link WalkGraphCompiler} and {@link #seal} can spread the work over several workers instead. */
    public StagedNavigationArtifact prepare(CapturedMapGeometry geometry, NavigationCompileSource source,
            Function<BlockPos, AcousticRoomId> roomAt, Runnable checkpoint) throws IOException {
        return seal(geometry.definition(), WalkGraphCompiler.compile(geometry, Runnable::run, 1, checkpoint).join(), source, roomAt,
            Runnable::run, 1, checkpoint);
    }

    /**
     * @param source the pinned path source, or null to use the paths stored with the map
     * @param slots how many threads may compile this map at the same time, including the calling one
     */
    public StagedNavigationArtifact seal(MapDefinition map, WalkGraph graph, NavigationCompileSource source,
            Function<BlockPos, AcousticRoomId> roomAt, Executor worker, int slots, Runnable checkpoint) throws IOException {
        requireWritable();
        PinnedNavigationIdentity identity;
        DirectionCompiler.Compiled compiled;
        try (var view = source == null ? new LegacySourceReader(map, LegacySourceReader.identity("map/" + map.id())) : source.open()) {
            identity = source == null || source.legacyIdentity() ? PinnedNavigationIdentity.legacy(NavigationValidationInput.from(map))
                : PinnedNavigationIdentity.capture(view, map, checkpoint);
            compiled = DirectionCompiler.compile(graph, map, view, roomAt, worker, slots, checkpoint);
        }

        var staging = root.resolve(".staging");
        DurableFiles.createDirectories(staging);
        var path = Files.createTempFile(staging, "navigation-", ".bin");
        try (var file = FileChannel.open(path, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            compiled.write(file, new DirectionFile.Header(map.artifactRevision(), identity.pathDigest(), identity.destinationDigest(),
                identity.compilationFingerprint()));
            file.force(true);
            return new StagedNavigationArtifact(path, new NavigationMetadata(map.artifactRevision(), hash(file, checkpoint), file.size()),
                identity, compiled.issues(), compiled.roads());
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
    }

    public long save(String template, long revision, StagedNavigationArtifact artifact) throws IOException {
        requireWritable();
        return artifact.promote(path(template, revision), revision);
    }

    public void verifyPublishedBytes(String template, NavigationMetadata receipt, Runnable checkpoint) throws IOException {
        try (var file = FileChannel.open(path(template, receipt.artifactRevision()), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            if (file.size() != receipt.encodedBytes() || !hash(file, checkpoint).equals(receipt.contentHash()))
                throw new InvalidNavigationArtifactException("Published navigation bytes differ from the validation receipt");
        }
    }

    static String hash(FileChannel file, Runnable checkpoint) throws IOException {
        var hash = net.methanium.veiled.hosting.catalogue.archive.PackageHashes.sha256Digest();
        var buffer = java.nio.ByteBuffer.allocate(64 * 1024);
        long position = 0;
        while (true) {
            checkpoint.run();
            int count = file.read(buffer, position);
            if (count < 0) return java.util.HexFormat.of().formatHex(hash.digest());
            position = Math.addExact(position, count);
            hash.update(buffer.flip());
            buffer.clear();
        }
    }

    public void delete(String template, long revision) {
        requireWritable();
        try { Files.deleteIfExists(path(template, revision)); }
        catch (IOException failure) { throw new IllegalStateException("Could not delete navigation", failure); }
    }
    public void quarantine(String template, long revision, Path destination) {
        requireWritable();
        Path source = path(template, revision);
        try {
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.quarantine(source, destination);
        } catch (IOException failure) {
            throw new IllegalStateException("Could not quarantine navigation artifact", failure);
        }
    }
    public Path path(String template, long revision) {
        return ArtifactPaths.revision(root, template, revision);
    }
}
