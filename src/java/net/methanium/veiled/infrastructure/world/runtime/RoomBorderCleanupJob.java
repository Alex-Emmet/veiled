package net.methanium.veiled.infrastructure.world.runtime;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.world.WorldWorkBudget;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.methanium.veiled.debug.performance.*;

public final class RoomBorderCleanupJob {
    private final ServerLevel level;
    private final List<BlockPos> positions;
    private final CompletableFuture<Void> future = new CompletableFuture<>();
    private final long started = System.nanoTime();
    private int cursor;
    private int removed;
    private boolean completionQueued;
    private BlockPos pendingRemoval;
    public RoomBorderCleanupJob(ServerLevel level, AcousticTopology topology) {
        this(level, topology.roomBorderPositions());
    }
    public RoomBorderCleanupJob(ServerLevel level, List<BlockPos> positions) {
        this.level = level; this.positions = List.copyOf(positions);
    }
    public CompletableFuture<Void> future() { return future; }
    public int total() { return positions.size(); }
    public int processed() { return cursor; }
    public int removed() { return removed; }
    public void cancel() { future.cancel(false); }
    public void step(WorldWorkBudget budget, int maxBlocks, long maxNanos) {
        if (!level.getServer().isSameThread()) throw new IllegalStateException("Border cleanup requires server thread");
        if (future.isDone() || completionQueued) return;
        long tickStarted = System.nanoTime();
        int processed = 0;
        try (var ignored = PerformanceTimer.start(PerformanceStage.ROOM_BORDER_REMOVAL)) {
            while (cursor < positions.size() && processed < maxBlocks && System.nanoTime() - tickStarted < maxNanos) {
                if (pendingRemoval == null) {
                    if (!budget.tryProbe()) break;
                    BlockPos pos = positions.get(cursor);
                    // Preparation owns the required chunk tickets throughout this job.
                    if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null)
                        throw new IllegalStateException("Room border chunk is not prepared");
                    if (level.getBlockState(pos).is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER)) pendingRemoval = pos;
                }
                if (pendingRemoval != null) {
                    if (!budget.tryAction()) break;
                    if (level.getBlockState(pendingRemoval).is(net.methanium.veiled.block.VeiledBlocks.ROOM_BORDER)
                            && level.setBlockAndUpdate(pendingRemoval, Blocks.AIR.defaultBlockState())) {
                        removed++;
                        PerformanceRegistry.shared.add(PerformanceCounter.ROOM_BORDERS_REMOVED, 1);
                    }
                    pendingRemoval = null;
                }
                cursor++;
                processed++;
            }
            if (cursor == positions.size()) {
                completionQueued = true;
                level.getServer().schedule(new net.minecraft.server.TickTask(level.getServer().getTickCount(), () -> {
                    PerformanceRegistry.shared.recordWall(PerformanceStage.ROOM_BORDER_REMOVAL, System.nanoTime() - started);
                    future.complete(null);
                }));
            }
        } catch (RuntimeException failure) { future.completeExceptionally(failure); }
    }
}
