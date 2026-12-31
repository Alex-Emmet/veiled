package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTestGrid;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.CaptureCredits;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.persistence.LegacySourceReader;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.minecraft.core.SectionPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.Strategy;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class ParallelMapCompilationTest {
    @TempDir Path directory;
    private final MapDefinition map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "test", "Test", "test",
        new CircularPlayArea(15.5, 5, 6), new VerticalPlayBounds(0, 3), null, List.of(), List.of(),
        GameConfigs.standard(), 1, null);

    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @Test void reversingCompilerCompletionOrderPreservesBothArtifacts() throws Exception {
        var first = compile("acoustic-first", false);
        var second = compile("navigation-first", true);
        assertArrayEquals(first.acoustic(), second.acoustic());
        assertArrayEquals(first.navigation(), second.navigation());
        var fixture = new Fixture("parallel");
        try (var workers = java.util.concurrent.Executors.newFixedThreadPool(2);
                var io = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var parallel = readArtifacts(fixture, fixture.start(workers, new PartitionWindow(workers, io, 2, 1)));
            assertArrayEquals(first.acoustic(), parallel.acoustic());
            assertArrayEquals(first.navigation(), parallel.navigation());
        }
    }

    @Test void publishedNavigationCanBeVerifiedAgainstTheExactValidatedBytes() throws Exception {
        var fixture = new Fixture("receipt");
        readArtifacts(fixture, fixture.start(Runnable::run));
        var navigation = fixture.store.navigationArtifacts();
        var input = net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.from(map);
        var receipt = navigation.validate(map.worldTemplateId(), map.artifactRevision(), input, () -> {});
        var installed = navigation.path(map.worldTemplateId(), map.artifactRevision());
        var bytes = Files.readAllBytes(installed);
        bytes[bytes.length - 1] ^= 1;
        Files.write(installed, bytes);
        assertThrows(net.methanium.veiled.spatial.navigation.InvalidNavigationArtifactException.class,
            () -> navigation.verifyPublishedBytes(map.worldTemplateId(), receipt, () -> {}));
    }

    @Test void reusedAcousticsLeavesOnlyNavigationToCompile() throws Exception {
        var fixture = new Fixture("reused-acoustics");
        var source = new LegacySourceReader(map, new UUID(7, 1));
        var input = new NavigationCompileSource(source.revision(), () -> source, true, true);
        var compilation = fixture.start(Runnable::run, null, input, false);
        compilation.finished().get(30, java.util.concurrent.TimeUnit.SECONDS);
        var compiled = compilation.result().join();
        try (var products = compiled.result()) {
            assertTrue(products.stagedNavigation().isPresent());
            assertThrows(IllegalStateException.class, products::topology);
            assertEquals(0, compiled.report().acousticCompilationNanos());
        }
        assertNoStaging(fixture);
    }

    @Test void navigationReleasesItsCaptureOnlyAfterEveryAdmittedWorkerHasStopped() throws Exception {
        var fixture = new Fixture("cancelled-walk");
        var tasks = new ArrayDeque<Runnable>();
        var source = new LegacySourceReader(map, new UUID(7, 1));
        var input = new NavigationCompileSource(source.revision(), () -> source, true, true);
        var compilation = fixture.start(tasks::addLast, new PartitionWindow(tasks::addLast, tasks::addLast, 2, 2), input, false);
        assertEquals(2, tasks.size());

        compilation.cancel();
        var held = tasks.removeLast();
        while (!tasks.isEmpty()) tasks.removeFirst().run();
        assertFalse(compilation.finished().isDone());
        assertTrue(fixture.sections().containsKey(SectionPos.asLong(0, 0, 0)));

        held.run();
        while (!tasks.isEmpty()) tasks.removeFirst().run();
        compilation.finished().get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertTrue(compilation.result().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        assertNoStaging(fixture);
    }

    @Test void discardingBothProductsPreservesBothCleanupFailures() throws Exception {
        var fixture = new Fixture("both-fail");
        var compilation = fixture.start(Runnable::run);
        compilation.finished().join();
        try (var products = compilation.result().join().result()) {
            Path navigation;
            try (var staged = Files.list(fixture.root.resolve("navigation/.staging"))) {
                navigation = staged.filter(Files::isRegularFile).findFirst().orElseThrow();
            }
            for (var staged : List.of(products.topology().stagedAcoustics(), navigation)) {
                Files.delete(staged);
                Files.createDirectory(staged);
                Files.writeString(staged.resolve("blocker"), "blocked cleanup");
            }
            var failure = assertThrows(java.nio.file.DirectoryNotEmptyException.class, products::close);
            assertEquals(1, failure.getSuppressed().length);
            assertInstanceOf(java.nio.file.DirectoryNotEmptyException.class, failure.getSuppressed()[0]);
            Files.delete(products.topology().stagedAcoustics().resolve("blocker"));
            Files.delete(navigation.resolve("blocker"));
        }
        assertNoStaging(fixture);
    }

    @Test void rejectedSiblingRetiresCaptureAndDiscardsSuccessfulStageAfterItReturns() {
        var fixture = new Fixture("rejected");
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(task -> {
            if (tasks.isEmpty()) tasks.addLast(task);
            else throw new RejectedExecutionException("full");
        });
        assertFalse(compilation.finished().isDone());
        assertTrue(fixture.sections().containsKey(SectionPos.asLong(0, 0, 0)));

        while (!tasks.isEmpty()) tasks.removeFirst().run();
        assertTrue(compilation.finished().isDone());
        assertInstanceOf(RejectedExecutionException.class, assertThrows(java.util.concurrent.CompletionException.class,
            () -> compilation.result().join()).getCause());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        assertNoStaging(fixture);
    }

    @Test void cancellingAfterOneStageDiscardsItsArtifactAndReleasesTheCapture() {
        var fixture = new Fixture("cancelled");
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(tasks::addLast);
        tasks.removeLast().run();
        assertFalse(compilation.finished().isDone());

        compilation.cancel();
        while (!tasks.isEmpty()) tasks.removeFirst().run();
        assertTrue(compilation.finished().isDone());
        assertTrue(compilation.result().isCompletedExceptionally());
        assertThrows(IllegalStateException.class, () -> fixture.sections().containsKey(0L));
        assertNoStaging(fixture);
    }

    private record ArtifactBytes(byte[] acoustic, byte[] navigation) {}

    private ArtifactBytes compile(String directoryName, boolean navigationFirst) throws Exception {
        var fixture = new Fixture(directoryName);
        var tasks = new ArrayDeque<Runnable>();
        var compilation = fixture.start(tasks::addLast);
        assertEquals(2, tasks.size());
        if (navigationFirst) tasks.removeFirst().run();
        else tasks.removeLast().run();
        assertFalse(compilation.result().isDone());

        while (!tasks.isEmpty()) tasks.removeFirst().run();
        return readArtifacts(fixture, compilation);
    }

    private ArtifactBytes readArtifacts(Fixture fixture, ParallelMapCompilation compilation) throws Exception {
        compilation.finished().get(15, java.util.concurrent.TimeUnit.SECONDS);
        try (var products = compilation.result().join().result()) {
            var navigation = fixture.store.navigationArtifacts();
            var staged = products.stagedNavigation().orElseThrow();
            navigation.save(map.worldTemplateId(), map.artifactRevision(), staged);
            var input = net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.from(map);
            var receipt = navigation.validate(map.worldTemplateId(), map.artifactRevision(), input, () -> {});
            assertEquals(staged.metadata(), receipt);
            navigation.verifyPublishedBytes(map.worldTemplateId(), receipt, () -> {});
            return new ArtifactBytes(Files.readAllBytes(products.topology().stagedAcoustics()),
                Files.readAllBytes(navigation.path(map.worldTemplateId(), map.artifactRevision())));
        }
    }

    private void assertNoStaging(Fixture fixture) {
        if (!Files.exists(fixture.root)) return;
        try (var files = Files.walk(fixture.root)) {
            assertTrue(files.noneMatch(Files::isRegularFile));
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    private final class Fixture {
        private final Path root;
        private final AcousticArtifactStore store;
        private final AcousticCaptureSpool spool = new AcousticCaptureSpool(Runnable::run);
        private final CapturedAcousticSections sections;

        Fixture(String directoryName) {
            root = directory.resolve(directoryName);
            store = new AcousticArtifactStore(root.resolve("acoustics"));
            var palette = new PalettedContainer<>(Blocks.AIR.defaultBlockState(),
                Strategy.createForBlockStates(Block.BLOCK_STATE_REGISTRY));
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
                palette.set(x, 0, z, Blocks.STONE.defaultBlockState());
            var snapshot = new AcousticSectionSnapshot(palette);
            var sections = new java.util.ArrayList<AcousticCaptureSpool.Section>();
            for (int x = 0; x <= 1; x++) for (int z = -1; z <= 0; z++)
                sections.add(new AcousticCaptureSpool.Section(SectionPos.asLong(x, 0, z), snapshot));
            spool.submit(sections, new CaptureCredits(1, AcousticCaptureSpool.BATCH_BYTES).tryReserve());
            this.sections = spool.seal();
        }

        ParallelMapCompilation start(java.util.concurrent.Executor worker) {
            return start(worker, null);
        }

        ParallelMapCompilation start(java.util.concurrent.Executor worker, PartitionWindow partitions) {
            return start(worker, partitions, null, true);
        }

        ParallelMapCompilation start(java.util.concurrent.Executor worker, PartitionWindow partitions, NavigationCompileSource source,
                boolean buildAcoustics) {
            return new ParallelMapCompilation(worker, store,
                buildAcoustics ? null : () -> AcousticTestGrid.topology(new AcousticGrid(9, 21, 0, 3, -1, 11)), store.navigationArtifacts(), map,
                new AcousticBounds(9, 21, 0, 3, -1, 11), sections, spool, NavigationPublicationMode.REQUIRED,
                new PreparationTrace(UUID.randomUUID()), 0, 0, 0, partitions, source, null);
        }

        CapturedAcousticSections sections() { return sections; }
    }
}
