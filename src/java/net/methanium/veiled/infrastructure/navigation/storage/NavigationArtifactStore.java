package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.methanium.veiled.infrastructure.world.storage.ArtifactPaths;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

import java.nio.file.*;
import java.nio.channels.FileChannel;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.RoadWitnessSpool;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import java.io.IOException;

public final class NavigationArtifactStore {
    private final Path root;
    private final boolean readOnly;
    private final NavigationAccounting accounting = new NavigationAccounting();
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
    public boolean hasSupportedFormat(String template, long revision, boolean requiresPaths) {
        try {
            int format = format(path(template, revision));
            return !requiresPaths || PagedNavigationFile.supportsPaths(format);
        } catch (IOException unreadable) {
            return false;
        }
    }

    public static int format(Path path) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)) {
            return format(file);
        }
    }

    public static void requireEncodedIdentity(Path path, long revision, int expectedFormat, Runnable checkpoint) throws IOException {
        checkpoint.run();
        int actualFormat = format(path);
        if (actualFormat != expectedFormat) {
            throw new InvalidNavigationArtifactException("Navigation format differs from the publication receipt");
        }
        long encodedRevision;
        if (actualFormat == NavigationArtifactCodec.FORMAT_VERSION) {
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                encodedRevision = NavigationArtifactCodec.encodedRevision(input);
            }
        } else {
            try (var artifact = PagedNavigationFile.open(path, checkpoint)) {
                encodedRevision = artifact.revision();
            }
        }
        if (encodedRevision != revision) throw new InvalidNavigationArtifactException("Navigation revision mismatch");
    }

    private static int format(FileChannel file) throws IOException {
        var stream = java.nio.channels.Channels.newInputStream(file);
        try (var input = new java.io.BufferedInputStream(new java.io.FilterInputStream(stream) {
            @Override public void close() {}
        })) {
            input.mark(8);
            int paged = PagedNavigationFile.detectFormat(input);
            if (paged != 0) return paged;
            input.reset();
            if (NavigationArtifactCodec.hasCurrentHeader(input)) return NavigationArtifactCodec.FORMAT_VERSION;
        } catch (java.io.EOFException | java.util.zip.ZipException malformed) {
            throw new InvalidNavigationArtifactException("Unreadable navigation format. Republish the map.", malformed);
        } finally {
            file.position(0);
        }
        throw new InvalidNavigationArtifactException("Unsupported navigation format. Republish the map.");
    }

    public LoadedNavigationArtifact loadArtifact(String template, long revision) throws IOException {
        return loadArtifact(template, revision, accounting, () -> {});
    }

    public LoadedNavigationArtifact loadArtifact(String template, long revision, IoCancellation cancellation) throws IOException {
        return loadArtifact(template, revision, accounting, cancellation::check);
    }

    private LoadedNavigationArtifact loadArtifact(String template, long revision, NavigationAccounting accounting,
            Runnable checkpoint) throws IOException {
        try (var file = FileChannel.open(path(template, revision))) {
            return decode(file, revision, accounting, checkpoint);
        }
    }

    private static LoadedNavigationArtifact decode(FileChannel file, long revision, NavigationAccounting accounting,
            Runnable checkpoint) throws IOException {
        try (var encoded = NavigationBytes.read(file, accounting, checkpoint)) {
            var artifact = NavigationArtifactCodec.decode(encoded, false, accounting, NavigationArtifactCodec.DEFAULT_POLICY, checkpoint);
            if (artifact.graph().revision() != revision) {
                artifact.close();
                throw new InvalidNavigationArtifactException("Navigation revision mismatch");
            }
            return artifact;
        }
    }

    public NavigationSourceLease loadSource(String template, long revision, List<PositionRegion> destinations,
            NavigationAccounting accounting, Runnable checkpoint, AutoCloseable packagePin) throws IOException {
        return loadSource(template, revision, new NavigationValidationInput(destinations, PathNetworkDefinition.EMPTY),
            accounting, checkpoint, packagePin);
    }

    public NavigationSourceLease loadSource(String template, long revision, NavigationValidationInput input,
            NavigationAccounting accounting, Runnable checkpoint, AutoCloseable packagePin) throws IOException {
        return loadSource(template, revision, input, accounting, checkpoint, packagePin, NavigationArtifactStore::retireSource);
    }

    public NavigationSourceLease loadSource(String template, long revision, NavigationValidationInput input,
            NavigationAccounting accounting, Runnable checkpoint, AutoCloseable packagePin,
            java.util.function.Consumer<AutoCloseable> retire) throws IOException {
        return openSource(template, revision, packagePin, retire, file -> {
            int format = format(file);
            if (PagedNavigationFile.stableDestinations(format))
                throw new InvalidNavigationArtifactException("Stable navigation destinations require their pinned source receipt");
            if (format != PagedNavigationFile.SHARDED_ROUTED_FORMAT
                    && !input.boundary().equals(net.methanium.veiled.position.boundary.BoundaryGeometryContract.V1))
                throw new InvalidNavigationArtifactException("Historical navigation has no boundary compilation fingerprint");
            NavigationMetadata metadata;
            PagedNavigationFile paged = null;
            if (PagedNavigationFile.supports(format)) {
                paged = PagedNavigationFile.open(file, checkpoint);
                if (paged.revision() != revision) throw new InvalidNavigationArtifactException("Navigation revision mismatch");
                paged.validate(input.destinations(), Path.of(System.getProperty("java.io.tmpdir")), checkpoint);
                paged.validatePaths(input, checkpoint);
                metadata = new NavigationMetadata(paged.revision(), format, paged.identity().movementProfile(),
                    hash(file, checkpoint), file.size(), List.of());
            } else {
                if (input.hasPaths()) throw new InvalidNavigationArtifactException("Legacy navigation cannot contain authored paths");
                try (var artifact = decode(file, revision, accounting, checkpoint)) {
                    artifact.validateDestinations(input.destinations(), checkpoint);
                    var graph = artifact.graph();
                    metadata = new NavigationMetadata(graph.revision(), format, graph.movementProfile(),
                        artifact.hash(), artifact.length(), graph.portals());
                }
            }
            checkpoint.run();
            return new FileNavigationSource(file, metadata, NavigationValidationReceipt.forSource(metadata, input), paged, packagePin);
        });
    }

    public NavigationSourceLease loadPublishedSource(String template, long revision, PublishedNavigationInput expected,
            Runnable checkpoint, AutoCloseable packagePin) throws IOException {
        return loadPublishedSource(template, revision, expected, checkpoint, packagePin, NavigationArtifactStore::retireSource);
    }

    public NavigationSourceLease loadPublishedSource(String template, long revision, PublishedNavigationInput expected,
            Runnable checkpoint, AutoCloseable packagePin, java.util.function.Consumer<AutoCloseable> retire) throws IOException {
        return openSource(template, revision, packagePin, retire, file -> {
            var blob = expected.receipt().blob();
            long size = file.size();
            if (size != blob.byteLength()) {
                throw new InvalidNavigationArtifactException("Published navigation bytes differ from their receipt");
            }
            String hash = hash(file, checkpoint);
            if (!hash.equals(blob.digest().hex())) {
                throw new InvalidNavigationArtifactException("Published navigation bytes differ from their receipt");
            }
            var paged = PagedNavigationFile.open(file, checkpoint);
            int format = paged.identity().formatVersion();
            if (MapCompatibility.authoredProofFormat(format) && format != PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT)
                throw new InvalidNavigationArtifactException("Obsolete corridor proof navigation requires republication");
            if (paged.revision() != revision || !PagedNavigationFile.shardedPaths(format)
                    || format != expected.receipt().compatibility().formatVersion()) {
                throw new InvalidNavigationArtifactException("Published navigation format or artifact revision differs from its receipt");
            }

            var scratch = Path.of(System.getProperty("java.io.tmpdir"));
            var identity = expected.identity();
            if (format == PagedNavigationFile.CORRIDOR_ENVELOPE_FORMAT
                    && (identity.formatVersion() != format
                        || !expected.receipt().compatibility().equals(NavigationValidationReceipt.publicationCompatibility(
                            format, paged.identity().movementProfile(), identity)))) {
                throw new InvalidNavigationArtifactException("Published corridor navigation receipt differs from its pinned source");
            }
            expected.source().read(checkpoint, pinned -> {
                paged.validate(pinned, scratch, checkpoint);
                paged.validatePaths(pinned, identity.pathDigest(), identity.compilationFingerprint(), scratch, checkpoint);
            });
            var metadata = new NavigationMetadata(revision, format, paged.identity().movementProfile(), hash, size, List.of());
            return new FileNavigationSource(file, metadata, NavigationValidationReceipt.forSource(metadata, identity), paged, packagePin);
        });
    }

    @FunctionalInterface
    private interface SourceRead {
        NavigationSourceLease open(FileChannel file) throws IOException;
    }

    private NavigationSourceLease openSource(String template, long revision, AutoCloseable pin,
            java.util.function.Consumer<AutoCloseable> retire, SourceRead read) throws IOException {
        FileChannel file = null;
        try {
            file = FileChannel.open(path(template, revision), StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            return read.open(file);
        } catch (IOException | RuntimeException | Error failure) {
            retire.accept(new NavigationSourceDisposal(file, pin));
            throw failure;
        }
    }

    private static void retireSource(AutoCloseable source) {
        net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
            "Rejected navigation source", CompletableFuture.completedFuture(null), source);
    }

    public NavigationMetadata validate(String template, long revision, List<PositionRegion> destinations, Runnable checkpoint)
            throws IOException {
        return validate(template, revision, new NavigationValidationInput(destinations, PathNetworkDefinition.EMPTY), checkpoint);
    }

    public NavigationMetadata validate(String template, long revision, NavigationValidationInput input, Runnable checkpoint)
            throws IOException {
        try (var source = loadSource(template, revision, input, accounting, checkpoint, null)) {
            return source.metadata();
        }
    }

    public StagedShardedPhysicalNavigation prepareShardedPhysical(CapturedMapGeometry geometry, Runnable checkpoint)
            throws IOException {
        return StagedShardedPhysicalNavigation.prepare(stagingDirectory(), geometry, checkpoint);
    }

    private Path stagingDirectory() throws IOException {
        requireWritable();
        var staging = root.resolve(".staging");
        DurableFiles.createDirectories(staging);
        return staging;
    }

    public StagedNavigationArtifact prepare(CapturedMapGeometry geometry, Runnable checkpoint) throws IOException {
        return prepareStaged(geometry, null, checkpoint);
    }

    public StagedNavigationArtifact prepare(CapturedMapGeometry geometry, NavigationCompileSource source, Runnable checkpoint)
            throws IOException {
        if (source == null) return prepare(geometry, checkpoint);

        StagedNavigationArtifact staged = null;
        try (var indexed = indexSource(geometry, source, checkpoint)) {
            staged = prepareStaged(geometry, indexed, checkpoint);
            return staged;
        } catch (IOException | RuntimeException | Error failure) {
            if (staged != null) ResourceCleanup.closeAfterFailure(staged, failure);
            throw failure;
        }
    }

    public IndexedSource indexSource(CapturedMapGeometry geometry, NavigationCompileSource source, Runnable checkpoint)
            throws IOException {
        checkpoint.run();
        var staging = stagingDirectory();
        var pinned = source.open();
        try {
            boolean strict = !pinned.routingPolicy().permitsPhysicalFallback();
            if (strict && source.legacyIdentity())
                throw new InvalidNavigationArtifactException("Authored-required navigation needs a native pinned source");
            int format = source.legacyIdentity() ? PagedNavigationFile.SHARDED_ROUTED_FORMAT
                : PinnedNavigationIdentity.compilationFormat(pinned);
            var identity = source.legacyIdentity() ? null : PinnedNavigationIdentity.capture(pinned, geometry.definition(), format, checkpoint);
            var anchors = PinnedSamplingAnchors.open(staging, pinned, geometry.definition(), checkpoint);
            return new IndexedSource(geometry, pinned, anchors, identity, format);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(pinned, failure);
            throw failure;
        }
    }

    public CompletableFuture<StagedShardedPhysicalNavigation> preparePhysical(IndexedSource indexed, Executor cpu, Executor io,
            Runnable checkpoint) {
        return preparePhysical(indexed, cpu, io, checkpoint, null);
    }

    public CompletableFuture<StagedShardedPhysicalNavigation> preparePhysical(IndexedSource indexed, Executor cpu, Executor io,
            Runnable checkpoint, java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        return preparePhysical(indexed.geometry, indexed, cpu, io, checkpoint, cleanupAdmission, null, null);
    }

    public CompletableFuture<StagedShardedPhysicalNavigation> preparePhysical(CapturedMapGeometry geometry, IndexedSource indexed,
            Executor cpu, Executor io, Runnable checkpoint, java.util.function.Consumer<AutoCloseable> cleanupAdmission,
            net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow partitions,
            net.methanium.veiled.infrastructure.world.preparation.PreparationTrace trace) {
        try {
            checkpoint.run();
            return StagedShardedPhysicalNavigation.prepareAsync(stagingDirectory(), geometry,
                indexed == null ? null : indexed.anchors, compilationFormat(indexed), cpu, io, checkpoint, cleanupAdmission, partitions, trace);
        } catch (IOException | RuntimeException failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }

    public RoadWitnessSpool compileWitnesses(IndexedSource indexed, StagedShardedPhysicalNavigation physical,
            Runnable checkpoint) throws IOException {
        return physical.compileWitnesses(indexed.pinned, indexed.identity != null, checkpoint);
    }

    public CompletableFuture<RoadWitnessSpool> compileWitnesses(IndexedSource indexed, StagedShardedPhysicalNavigation physical,
            Executor cpu, Executor io, Runnable checkpoint) {
        return compileWitnesses(indexed, physical, cpu, io, checkpoint, null);
    }

    public CompletableFuture<RoadWitnessSpool> compileWitnesses(IndexedSource indexed, StagedShardedPhysicalNavigation physical,
            Executor cpu, Executor io, Runnable checkpoint, java.util.function.Consumer<AutoCloseable> cleanupAdmission) {
        return physical.compileWitnesses(indexed.pinned, indexed.identity != null, cpu, io, checkpoint, cleanupAdmission);
    }

    public StagedNavigationArtifact sealIndexed(IndexedSource indexed, StagedShardedPhysicalNavigation physical,
            RoadWitnessSpool witnesses, Runnable checkpoint) throws IOException {
        return seal(stagingDirectory(), indexed, physical, witnesses, checkpoint);
    }

    public StagedNavigationArtifact sealPrepared(StagedShardedPhysicalNavigation physical, Runnable checkpoint) throws IOException {
        return seal(stagingDirectory(), null, physical, null, checkpoint);
    }

    private StagedNavigationArtifact prepareStaged(CapturedMapGeometry geometry, IndexedSource indexed, Runnable checkpoint)
            throws IOException {
        var staging = stagingDirectory();
        StagedNavigationArtifact sealed = null;
        try (var physical = StagedShardedPhysicalNavigation.prepare(staging, geometry,
                indexed == null ? null : indexed.anchors, compilationFormat(indexed), checkpoint)) {
            try (var witnesses = MapCompatibility.authoredProofFormat(compilationFormat(indexed))
                    ? compileWitnesses(indexed, physical, checkpoint) : null) {
                sealed = seal(staging, indexed, physical, witnesses, checkpoint);
            }
            return sealed;
        } catch (IOException | RuntimeException | Error failure) {
            if (sealed != null) ResourceCleanup.closeAfterFailure(sealed, failure);
            throw failure;
        }
    }

    private static int compilationFormat(IndexedSource indexed) {
        return indexed == null ? PagedNavigationFile.SHARDED_ROUTED_FORMAT : indexed.format;
    }

    private StagedNavigationArtifact seal(Path staging, IndexedSource indexed, StagedShardedPhysicalNavigation physical,
            RoadWitnessSpool witnesses, Runnable checkpoint) throws IOException {
        var path = Files.createTempFile(staging, "navigation-", ".bin");
        try {
            return physical.seal(path, indexed == null ? null : indexed.pinned,
                indexed == null ? null : indexed.identity, witnesses, checkpoint);
        } catch (Throwable failure) {
            try { Files.deleteIfExists(path); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public static final class IndexedSource implements AutoCloseable {
        private final CapturedMapGeometry geometry;
        private final View pinned;
        private final PinnedSamplingAnchors anchors;
        private final PinnedNavigationIdentity identity;
        private final int format;
        private boolean anchorsClosed, pinClosed;

        private IndexedSource(CapturedMapGeometry geometry, View pinned, PinnedSamplingAnchors anchors, PinnedNavigationIdentity identity,
                int format) {
            this.geometry = geometry;
            this.pinned = pinned;
            this.anchors = anchors;
            this.identity = identity;
            this.format = format;
        }

        @Override public synchronized void close() throws IOException {
            try {
                if (!anchorsClosed) {
                    anchors.close();
                    anchorsClosed = true;
                }
            } catch (IOException | RuntimeException | Error failure) {
                ResourceCleanup.closeAfterFailure(this::closePin, failure);
                throw failure;
            }
            closePin();
        }

        private void closePin() {
            if (!pinClosed) {
                pinned.close();
                pinClosed = true;
            }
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

    public long save(String template, long revision, NavigationGraph graph) {
        requireWritable();
        if (graph.revision() != revision) throw new IllegalArgumentException("Navigation revision mismatch");
        Path target = path(template, revision), staging = target.resolveSibling(target.getFileName() + ".tmp");
        try {
            byte[] bytes = NavigationArtifactCodec.encode(graph);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.createDirectories(target.getParent());
            Files.write(staging, bytes);
            net.methanium.veiled.infrastructure.world.storage.DurableFiles.replace(staging, target);
            return bytes.length;
        } catch (IOException failure) {
            try { Files.deleteIfExists(staging); } catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw new IllegalStateException("Could not publish navigation", failure);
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
