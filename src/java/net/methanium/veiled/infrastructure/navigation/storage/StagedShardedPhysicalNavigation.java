package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.infrastructure.navigation.compilation.ShardedPhysicalCompiler;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class StagedShardedPhysicalNavigation implements AutoCloseable {
    private final Path directory;
    private final MapDefinition definition;
    private final String identity;

    static StagedShardedPhysicalNavigation prepare(Path staging, CapturedMapGeometry geometry, Runnable checkpoint)
            throws IOException {
        var directory = Files.createTempDirectory(staging, "physical-navigation-");
        try {
            var identity = ShardedPhysicalCompiler.compile(geometry, directory.resolve("physical.bin"), checkpoint);
            var staged = new StagedShardedPhysicalNavigation(directory, geometry.definition(), identity);
            try (var source = staged.open(checkpoint)) {
                source.validatePageStructure(checkpoint);
            }
            return staged;
        } catch (IOException | RuntimeException failure) {
            ResourceCleanup.closeAfterFailure(() -> FileTreeOps.deleteTree(directory), failure);
            throw failure;
        }
    }

    private StagedShardedPhysicalNavigation(Path directory, MapDefinition definition, String identity) {
        this.directory = directory;
        this.definition = definition;
        this.identity = identity;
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

    StagedNavigationArtifact seal(Path target, Runnable checkpoint) throws IOException {
        var input = NavigationValidationInput.from(definition);
        var staged = directory.resolve("physical.bin");
        List<ValidationIssue> issues;
        try (var physical = open(checkpoint)) {
            issues = PagedNavigationFile.sealShardedPaths(staged, identity, revision(), input, output -> input.hasPaths()
                    ? PathNetworkCompiler.compileTo(definition, physical, directory, checkpoint, output) : List.of(), checkpoint);
        }
        try (var sealed = PagedNavigationFile.open(staged, checkpoint)) {
            sealed.validate(input.destinations(), directory, checkpoint);
            sealed.validatePaths(input, directory, checkpoint);
        }
        checkpoint.run();
        DurableFiles.replace(staged, target);
        return new StagedNavigationArtifact(target, revision(), issues, input);
    }

    @Override public void close() throws IOException { FileTreeOps.deleteTree(directory); }
}
