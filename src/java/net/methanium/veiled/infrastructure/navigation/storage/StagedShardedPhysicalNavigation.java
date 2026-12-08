package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import static net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.NavigationStep.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.compilation.PinnedSamplingAnchors;
import net.methanium.veiled.infrastructure.navigation.compilation.ShardedPhysicalCompiler;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.RoadWitnessSpool;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.NavigationWork;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class StagedShardedPhysicalNavigation implements AutoCloseable {
    private final Path directory;
    private final MapDefinition definition;
    private final String identity;
    private final NavigationWork metrics;
    private final int format;

    static StagedShardedPhysicalNavigation prepare(Path staging, CapturedMapGeometry geometry, Runnable checkpoint)
            throws IOException {
        return prepare(staging, geometry, null, PagedNavigationFile.SHARDED_ROUTED_FORMAT, checkpoint);
    }

    static StagedShardedPhysicalNavigation prepare(Path staging, CapturedMapGeometry geometry, PinnedSamplingAnchors anchors,
            int format, Runnable checkpoint) throws IOException {
        var directory = Files.createTempDirectory(staging, "physical-navigation-");
        try {
            var profile = PagedNavigationFile.movement(format);
            var target = directory.resolve("physical.bin");
            var identity = MapCompatibility.authoredProofFormat(format)
                ? ShardedPhysicalCompiler.compileCertified(geometry, target, anchors, profile, checkpoint)
                : ShardedPhysicalCompiler.compile(geometry, target, anchors, profile, checkpoint);
            return validated(directory, geometry.definition(), identity, format, checkpoint, null);
        } catch (IOException | RuntimeException | Error failure) {
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(directory), failure);
            throw failure;
        }
    }

    static CompletableFuture<StagedShardedPhysicalNavigation> prepareAsync(Path staging, CapturedMapGeometry geometry,
            PinnedSamplingAnchors anchors, int format, Executor cpu, Executor io, Runnable checkpoint,
            Consumer<AutoCloseable> cleanupAdmission, PartitionWindow partitions, PreparationTrace trace) throws IOException {
        var directory = Files.createTempDirectory(staging, "physical-navigation-");
        var profile = PagedNavigationFile.movement(format);
        return ShardedPhysicalCompiler.compileAsync(geometry, directory.resolve("physical.bin"), anchors, profile, cpu, io,
                checkpoint, cleanupAdmission, partitions, trace, MapCompatibility.authoredProofFormat(format))
            .thenApply(identity -> {
                try {
                    return validated(directory, geometry.definition(), identity, format, checkpoint, trace == null ? null : trace.navigation());
                } catch (IOException failure) {
                    throw new CompletionException(failure);
                }
            }).whenComplete((prepared, failure) -> {
                if (failure != null) {
                    var cause = failure instanceof CompletionException wrapped ? wrapped.getCause() : failure;
                    var disposal = new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(
                        java.util.List.of(() -> FileTreeOps.deleteTree(directory)));
                    try { disposal.close(); }
                    catch (IOException cleanup) {
                        cause.addSuppressed(cleanup);
                        disposal.retainAfterFailure(cause, cleanupAdmission);
                    }
                }
            });
    }

    private static StagedShardedPhysicalNavigation validated(Path directory, MapDefinition definition,
            String identity, int format, Runnable checkpoint, NavigationWork metrics) throws IOException {
        var staged = new StagedShardedPhysicalNavigation(directory, definition, identity, format, metrics);
        try (var measurement = NavigationWork.measure(metrics, VALIDATE_PHYSICAL); var source = staged.open(checkpoint)) {
            source.validatePageStructure(checkpoint);
        }
        return staged;
    }

    private StagedShardedPhysicalNavigation(Path directory, MapDefinition definition, String identity, int format, NavigationWork metrics) {
        this.directory = directory;
        this.definition = definition;
        this.identity = identity;
        this.format = format;
        this.metrics = metrics;
    }

    public long revision() { return definition.artifactRevision(); }

    public List<ValidationIssue> compileRoutes(PathNetworkCompiler.Output output, Runnable checkpoint) throws IOException {
        try (var physical = open(checkpoint)) {
            return PathNetworkCompiler.compileTo(definition, physical, directory, checkpoint, output);
        }
    }

    public ShardedNavigationFile open(Runnable checkpoint) throws IOException {
        return ShardedNavigationFile.open(directory.resolve("physical.bin"), identity, checkpoint);
    }

    RoadWitnessSpool compileWitnesses(View pinned, boolean stableDestinations, Runnable checkpoint) throws IOException {
        try (var physical = open(checkpoint)) {
            return RoadWitnessSpool.write(directory, stableDestinations,
                output -> PathNetworkCompiler.compileStaged(definition, pinned, physical, directory, stableDestinations,
                    MapCompatibility.authoredProofFormat(format), checkpoint, output),
                checkpoint);
        }
    }

    CompletableFuture<RoadWitnessSpool> compileWitnesses(View pinned, boolean stableDestinations, Executor cpu, Executor io,
            Runnable checkpoint) {
        return compileWitnesses(pinned, stableDestinations, cpu, io, checkpoint, null);
    }

    CompletableFuture<RoadWitnessSpool> compileWitnesses(View pinned, boolean stableDestinations, Executor cpu, Executor io,
            Runnable checkpoint, Consumer<AutoCloseable> cleanupAdmission) {
        return PathNetworkCompiler.compileWitnesses(definition, pinned, directory.resolve("physical.bin"), identity,
            stableDestinations, MapCompatibility.authoredProofFormat(format), cpu, io, checkpoint, cleanupAdmission);
    }

    StagedNavigationArtifact seal(Path target, View pinned, PinnedNavigationIdentity identity, RoadWitnessSpool witnesses,
            Runnable checkpoint) throws IOException {
        var input = NavigationValidationInput.from(definition);
        var expected = identity == null ? PinnedNavigationIdentity.legacy(input, format) : identity;
        boolean stableDestinations = identity != null;
        if (stableDestinations != PagedNavigationFile.stableDestinations(format))
            throw new IllegalArgumentException("Navigation format and compilation source differ");
        var staged = directory.resolve("physical.bin");
        boolean corridorProofs = MapCompatibility.authoredProofFormat(format);
        List<ValidationIssue> issues;
        try (var measurement = NavigationWork.measure(metrics, SEAL_WRITE); var physical = open(checkpoint)) {
            if (corridorProofs) {
                if (pinned == null || witnesses == null)
                    throw new InvalidNavigationArtifactException("Missing pinned source or compiled corridor witnesses");
                issues = PagedNavigationFile.sealCorridorProofs(staged, this.identity, definition, pinned,
                    output -> witnesses.replay(physical, output, checkpoint), checkpoint);
            } else {
                issues = PagedNavigationFile.sealShardedPaths(staged, this.identity, revision(), expected.pathDigest(),
                    expected.compilationFingerprint(), format, output -> {
                        if (witnesses != null) return witnesses.replay(physical, output, checkpoint);
                        if (pinned != null) {
                            return PathNetworkCompiler.compileTo(definition, pinned, physical, directory, stableDestinations,
                                checkpoint, output);
                        }
                        return input.hasPaths()
                            ? PathNetworkCompiler.compileTo(definition, physical, directory, checkpoint, output) : List.of();
                    }, checkpoint);
            }
        }
        NavigationMetadata metadata;
        try (var sealed = PagedNavigationFile.open(staged, checkpoint)) {
            if (!corridorProofs) {
                try (var measurement = NavigationWork.measure(metrics, SEAL_VALIDATE_GRAPH)) {
                    if (!stableDestinations) sealed.validate(input.destinations(), directory, checkpoint);
                    else sealed.validate(pinned, directory, checkpoint);
                }
                try (var measurement = NavigationWork.measure(metrics, SEAL_VALIDATE_PATHS)) {
                    if (pinned == null) sealed.validatePaths(input, directory, checkpoint);
                    else sealed.validatePaths(pinned, expected.pathDigest(), expected.compilationFingerprint(), directory, checkpoint);
                }
            }
            try (var measurement = NavigationWork.measure(metrics, SEAL_HASH); var file = java.nio.channels.FileChannel.open(staged)) {
                metadata = new NavigationMetadata(revision(), format, sealed.identity().movementProfile(),
                    NavigationArtifactStore.hash(file, checkpoint), file.size(), List.of());
            }
        }
        checkpoint.run();
        DurableFiles.replace(staged, target);
        return new StagedNavigationArtifact(target, metadata, issues, expected);
    }

    @Override public void close() throws IOException { FileTreeOps.deleteTree(directory); }
}
