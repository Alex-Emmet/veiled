package net.methanium.veiled.infrastructure.navigation.compilation;

import static net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.NavigationStep.*;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import net.methanium.veiled.infrastructure.acoustic.compilation.AcousticSectionSnapshot;
import net.methanium.veiled.infrastructure.acoustic.compilation.CapturedAcousticSections;
import net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal;
import net.methanium.veiled.spatial.navigation.page.NavigationMovementProfile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedArcSpool;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.NavigationWork;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler.PartitionWindow;
import net.minecraft.core.SectionPos;

/** Bounded detached traversals with source-ordered writes. */
final class PhysicalNavigationCompilation {
    private static final int BUFFERED_WINDOWS = 2;

    private final CapturedMapGeometry source;
    private final Path target;
    private final PinnedSamplingAnchors anchors;
    private final NavigationMovementProfile profile;
    private final boolean certifyLinearMotion;
    private final boolean seedIndex;
    private NavigationSamplingAnchors legacy;
    private final Runnable checkpoint;
    private final PartitionWindow partitions;
    private final PreparationTrace trace;
    private final NavigationWork metrics;
    private final NavigationCompileSteps<String> work;
    private final NavigationCompileSteps<String> scheduling;
    private final Resources resources;
    private Iterator<SectionPos> sections;
    private int slots = 1;
    private boolean stopped;

    PhysicalNavigationCompilation(CapturedMapGeometry source, Path target, PinnedSamplingAnchors anchors,
            NavigationMovementProfile profile, Executor cpu, Executor io, Runnable checkpoint, Consumer<AutoCloseable> cleanupAdmission,
            PartitionWindow partitions, PreparationTrace trace, boolean certifyLinearMotion, boolean seedIndex) {
        this.source = source;
        this.target = target;
        this.anchors = anchors;
        this.profile = profile;
        this.certifyLinearMotion = certifyLinearMotion;
        this.seedIndex = seedIndex;
        this.checkpoint = checkpoint;
        this.partitions = partitions;
        this.trace = trace;
        metrics = trace == null ? null : trace.navigation();
        work = new NavigationCompileSteps<>(metrics == null ? cpu : metrics.trackedExecutor(CPU_QUEUE, cpu),
            metrics == null ? io : metrics.trackedExecutor(ARTIFACT_QUEUE, io), checkpoint, cleanupAdmission);
        scheduling = work.child();
        resources = work.own(new Resources());
    }

    CompletableFuture<String> start() {
        scheduling.settledResult().whenComplete(this::finish);
        if (partitions == null) {
            if (metrics != null) metrics.admitted(1, 0);
            scheduling.io(this::open);
        } else {
            long requested = System.nanoTime();
            partitions.reserve().whenComplete((reservation, failure) -> {
                if (failure != null) scheduling.fail(failure);
                else {
                    resources.reservation = reservation;
                    slots = Math.clamp(source.sections().size(), 1, reservation.slots());
                    if (metrics != null) metrics.admitted(slots, System.nanoTime() - requested);
                    scheduling.io(this::open);
                }
            });
        }
        return work.settledResult();
    }

    private void finish(String identity, Throwable failure) {
        if (failure == null) {
            work.io(() -> {
                work.close(resources);
                work.complete(identity);
            });
        } else {
            var cause = failure instanceof CompletionException wrapped ? wrapped.getCause() : failure;
            // The scheduler is settled, but children may still be writing their spools.
            var children = resources.windows.stream().map(window -> window.completion).toArray(CompletableFuture<?>[]::new);
            CompletableFuture.allOf(children).whenComplete((ignored, childFailure) -> work.fail(cause));
        }
    }

    private void open() throws IOException {
        if (anchors == null) legacy = new NavigationSamplingAnchors(source.definition());
        resources.writer = ShardedNavigationFile.openWriter(target, checkpoint);
        sections = source.sections() instanceof CapturedAcousticSections
            ? source.sections().keySet().stream().map(SectionPos::of).iterator()
            : PagedNavigationCompiler.orderedSections(source).iterator();
        advance();
    }

    private synchronized void advance() throws IOException {
        if (stopped) return;

        try {
            advanceWindows();
            if (resources.windows.isEmpty() && !sections.hasNext()) {
                stopped = true;
                String identity;
                try (var measurement = NavigationWork.measure(metrics, FINISH_WRITER)) {
                    identity = resources.writer.finish();
                }
                scheduling.complete(identity);
            }
        } catch (IOException | RuntimeException | Error failure) {
            stopped = true;
            throw failure;
        }
    }

    private void advanceWindows() throws IOException {
        int running = 0;
        for (var window : resources.windows) {
            if (window.completion.isDone()) window.completion.join();
            else running++;
        }
        if (metrics != null) metrics.readyWindows(resources.windows.size() - running);

        int capacity = slots == 1 ? 1 : slots + BUFFERED_WINDOWS;
        var loaded = new HashMap<Long, AcousticSectionSnapshot>();
        running = fill(running, slots, capacity, loaded);
        while (!resources.windows.isEmpty() && resources.windows.getFirst().completion.isDone()) {
            var window = resources.windows.getFirst();
            window.completion.join();
            if (metrics != null) metrics.waited(READY_TO_MERGE, System.nanoTime() - window.builtAt);
            try (var measurement = NavigationWork.measure(metrics, MERGE_WINDOW)) {
                window.output.write(resources.writer);
                window.close();
            }
            resources.windows.removeFirst();
            if (trace != null) trace.compiled(1);
            running = fill(running, slots, capacity, loaded);
        }
    }

    private int fill(int running, int slots, int capacity, HashMap<Long, AcousticSectionSnapshot> loaded) throws IOException {
        while (running < slots && resources.windows.size() < capacity && sections.hasNext()) {
            Window detached;
            try (var measurement = NavigationWork.measure(metrics, LOAD_WINDOW)) {
                checkpoint.run();
                var window = new NavigationCompileWindow(sections.next());
                var snapshots = new HashMap<Long, AcousticSectionSnapshot>();
                for (long key : window.sections(source)) {
                    checkpoint.run();
                    snapshots.put(key, loaded.computeIfAbsent(key, source.sections()::get));
                }
                var geometry = new CapturedMapGeometry(source.definition(), snapshots);
                var windowAnchors = anchors == null ? legacy : anchors.window(window);
                detached = new Window(window, geometry, windowAnchors, new ShardedArcSpool(target.getParent()));
            }
            resources.windows.addLast(detached);
            detached.start();
            running++;
        }
        return running;
    }

    private final class Window implements AutoCloseable {
        private final NavigationCompileWindow window;
        private final ShardedArcSpool arcs;
        private final NavigationCompileSteps<Void> steps;
        private final CompletableFuture<Void> completion;
        private CapturedMapGeometry geometry;
        private NavigationSamplingAnchors windowAnchors;
        private ShardedPhysicalCompiler.WindowOutput output;
        private NavigationGraphCompiler.WindowTraversal traversal;
        private long queuedAt;
        private long builtAt;

        Window(NavigationCompileWindow window, CapturedMapGeometry geometry,
                NavigationSamplingAnchors windowAnchors, ShardedArcSpool arcs) {
            this.window = window;
            this.geometry = geometry;
            this.windowAnchors = windowAnchors;
            this.arcs = arcs;
            output = new ShardedPhysicalCompiler.WindowOutput(window, arcs, checkpoint, certifyLinearMotion, seedIndex);
            steps = work.child();
            completion = steps.settledResult();
        }

        void start() {
            if (metrics != null) queuedAt = System.nanoTime();
            completion.whenComplete((ignored, failure) -> scheduling.io(PhysicalNavigationCompilation.this::advance));
            steps.cpu(() -> {
                try (var measurement = NavigationWork.measure(metrics, DISCOVER_NODES)) {
                    traversal = NavigationGraphCompiler.startWindow(geometry, window, windowAnchors, profile, checkpoint, output);
                }
                buildBatch();
            });
        }

        private void buildBatch() {
            boolean complete;
            try (var measurement = NavigationWork.measure(metrics, CHECK_EDGES)) {
                complete = traversal.advance(ShardedPhysicalCompiler.TRAVERSAL_BATCH);
            }
            steps.io(() -> {
                try (var measurement = NavigationWork.measure(metrics, FLUSH_ARCS)) {
                    output.flush();
                }
                if (!complete) steps.cpu(this::buildBatch);
                else {
                    if (metrics != null) {
                        builtAt = System.nanoTime();
                        metrics.built(window.center(), queuedAt, builtAt, traversal.stats());
                    }
                    releaseTraversal();
                    steps.complete(null);
                }
            });
        }

        private void releaseTraversal() {
            traversal = null;
            geometry = null;
            windowAnchors = null;
        }

        @Override public void close() throws IOException {
            releaseTraversal();
            output = null;
            arcs.close();
        }
    }

    private final class Resources implements AutoCloseable {
        private PartitionWindow.Reservation reservation;
        private ShardedNavigationFile.PageWriter writer;
        private final ArrayDeque<Window> windows = new ArrayDeque<>();
        private RetainedDisposal retiring;

        @Override public void close() throws IOException {
            if (retiring == null) {
                var owned = new ArrayList<AutoCloseable>(windows);
                if (writer != null) owned.add(writer);
                retiring = new RetainedDisposal(owned);
                windows.clear();
                writer = null;
            }
            retiring.close();
            // A failed spool close retains both cleanup ownership and the aggregate admission allowance.
            if (reservation != null) {
                reservation.close();
                reservation = null;
            }
        }
    }
}
