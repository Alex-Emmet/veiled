package net.methanium.veiled.acoustic;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;

public final class AcousticCompilationJob {
    public enum Phase { SCANNING, BUILDING_ROOMS, COMPLETE, FAILED, CANCELLED }
    private final MapDefinition map;
    private final java.util.function.Function<BlockPos, BlockState> blockState;
    private final AcousticGrid grid;
    private AcousticSnapshotCapture capture;
    private BlockState[] cells;
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private final CompletableFuture<AcousticTopology> future = new CompletableFuture<>();
    private Phase phase = Phase.SCANNING;
    private int scanIndex;
    private CompletableFuture<AcousticTopology> roomFuture;
    private java.util.concurrent.Future<?> roomTask;
    private final java.util.concurrent.Executor worker;
    private final long captureStarted = System.nanoTime();

    public AcousticCompilationJob(ServerLevel level, MapDefinition map) {
        this(level, map, java.util.concurrent.ForkJoinPool.commonPool());
    }

    public AcousticCompilationJob(ServerLevel level, MapDefinition map, java.util.concurrent.Executor worker) {
        this(map, pos -> {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic compilation requires the server thread");
            return level.getBlockState(pos);
        }, level.getMinY(), level.getMaxY(), worker);
        capture = new AcousticSnapshotCapture(level, grid);
        cells = null;
    }

    AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY) {
        this(map, blockState, worldMinY, worldMaxY, Runnable::run);
    }

    AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY, java.util.concurrent.Executor worker) {
        this.map = map;
        this.blockState = blockState;
        this.worker = worker;
        var area = map.playArea();
        var bounds = map.verticalBounds().clampedTo(worldMinY, worldMaxY);
        grid = new AcousticGrid(Mth.floor(area.centerX() - area.radius()), Mth.floor(area.centerX() + area.radius()),
            bounds.minY(), bounds.maxY(), Mth.floor(area.centerZ() - area.radius()), Mth.floor(area.centerZ() + area.radius()));
        cells = new BlockState[grid.cellCount()];
    }

    public CompletableFuture<AcousticTopology> future() { return future; }
    public Phase phase() { return phase; }
    public AcousticCompilationProgress progress() { return new AcousticCompilationProgress(phase, scanIndex, grid.cellCount()); }

    public void step(AcousticCompilationBudget budget) {
        if (future.isDone()) return;
        try {
            switch (phase) {
                case SCANNING -> scan(budget);
                case BUILDING_ROOMS -> {
                    if (roomFuture.isDone()) {
                        AcousticTopology topology = roomFuture.join();
                        phase = Phase.COMPLETE;
                        future.complete(topology);
                    }
                }
                default -> {}
            }
        } catch (RuntimeException failure) {
            phase = Phase.FAILED;
            future.completeExceptionally(failure);
        }
    }

    private void scan(AcousticCompilationBudget budget) {
        long started = System.nanoTime();
        if (capture != null) {
            boolean complete = capture.step(budget);
            scanIndex = (int) (capture.progress() * grid.cellCount());
            if (complete) startCompiler();
            return;
        }
        int remaining = budget.maxScanCells();
        while (remaining-- > 0 && scanIndex < grid.cellCount()
                && System.nanoTime() - started < budget.scanNanosPerTick()) {
            int index = scanIndex++;
            int x = grid.xAt(index), y = grid.yAt(index), z = grid.zAt(index);
            if (!map.playArea().contains(x, z)) continue;
            mutable.set(x, y, z);
            BlockState state = blockState.apply(mutable);
            cells[index] = state;
        }
        if (scanIndex == grid.cellCount()) {
            startCompiler();
        }
    }

    private void startCompiler() {
        net.methanium.veiled.Veiled.LOGGER.info("Map {} section capture completed in {} ms", map.id(), (System.nanoTime() - captureStarted) / 1_000_000.0);
        var sections = capture == null ? java.util.Map.<Long, AcousticSectionSnapshot>of() : capture.finish();
        BlockState[] capturedCells = cells;
        MapDefinition definition = map;
        AcousticGrid bounds = grid;
        var completion = new CompletableFuture<AcousticTopology>();
        roomFuture = completion;
        // Capture only detached inputs. The worker must not retain this job or its live-world reader.
        var task = new java.util.concurrent.FutureTask<Void>(() -> {
            try { completion.complete(AcousticTopologyCompiler.compile(definition, bounds, sections, capturedCells)); }
            catch (Throwable failure) { completion.completeExceptionally(failure); }
            return null;
        });
        roomTask = task;
        worker.execute(task);
        phase = Phase.BUILDING_ROOMS;
    }

    public void cancel() {
        if (future.isDone()) return;
        phase = Phase.CANCELLED;
        if (roomTask != null) roomTask.cancel(true);
        if (roomFuture != null) roomFuture.cancel(false);
        future.completeExceptionally(new CancellationException("Acoustic runtime released"));
    }
}
