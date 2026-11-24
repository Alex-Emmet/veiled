package net.methanium.veiled.infrastructure.navigation.storage;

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
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.position.PositionRegion;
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
        FileChannel file = null;
        try {
            var path = path(template, revision);
            file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
            int format = format(file);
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
        } catch (Throwable failure) {
            if (file != null) ResourceCleanup.closeAfterFailure(file, failure);
            if (packagePin != null) ResourceCleanup.closeAfterFailure(packagePin, failure);
            throw failure;
        }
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
        var staging = stagingDirectory();
        var path = Files.createTempFile(staging, "navigation-", ".bin");
        try (var physical = StagedShardedPhysicalNavigation.prepare(staging, geometry, checkpoint)) {
            return physical.seal(path, checkpoint);
        } catch (Throwable failure) {
            try { Files.deleteIfExists(path); }
            catch (IOException cleanup) { failure.addSuppressed(cleanup); }
            throw failure;
        }
    }

    public long save(String template, long revision, StagedNavigationArtifact artifact) throws IOException {
        requireWritable();
        return artifact.promote(path(template, revision), revision);
    }

    private static String hash(FileChannel file, Runnable checkpoint) throws IOException {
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
