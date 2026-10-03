package net.methanium.veiled.acoustic;

import java.util.ArrayList;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.map.MapDefinition;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

public final class AcousticCompilationJob {
    public enum Phase { SCANNING, BUILDING_ROOMS, COMPLETE, FAILED, CANCELLED }
    private final MapDefinition map;
    private final java.util.function.Function<BlockPos, BlockState> blockState;
    private final AcousticGrid grid;
    private final AcousticClassifier classifier = new AcousticClassifier();
    private final ArrayList<BlockPos> borders = new ArrayList<>();
    private final ArrayList<PortalDescriptor> portals = new ArrayList<>();
    private final BlockPos.MutableBlockPos mutable = new BlockPos.MutableBlockPos();
    private final CompletableFuture<AcousticTopology> future = new CompletableFuture<>();
    private Phase phase = Phase.SCANNING;
    private int scanIndex;
    private NightRoomIndexBuilder rooms;

    public AcousticCompilationJob(ServerLevel level, MapDefinition map) {
        this(map, pos -> {
            if (!level.getServer().isSameThread()) throw new IllegalStateException("Acoustic compilation requires the server thread");
            return level.getBlockState(pos);
        }, level.getMinY(), level.getMaxY());
    }

    AcousticCompilationJob(MapDefinition map, java.util.function.Function<BlockPos, BlockState> blockState,
            int worldMinY, int worldMaxY) {
        this.map = map;
        this.blockState = blockState;
        var area = map.playArea();
        var bounds = map.verticalBounds().clampedTo(worldMinY, worldMaxY);
        grid = new AcousticGrid(Mth.floor(area.centerX() - area.radius()), Mth.floor(area.centerX() + area.radius()),
            bounds.minY(), bounds.maxY(), Mth.floor(area.centerZ() - area.radius()), Mth.floor(area.centerZ() + area.radius()));
    }

    public CompletableFuture<AcousticTopology> future() { return future; }
    public Phase phase() { return phase; }
    public String progress() {
        return "phase=" + phase + " scanned=" + scanIndex + "/" + grid.cellCount()
            + " roomSeeds=" + (rooms == null ? 0 : rooms.seedsProcessed()) + "/" + grid.cellCount()
            + " roomWork=" + (rooms == null ? 0 : rooms.processed());
    }

    public void step(AcousticCompilationBudget budget) {
        if (future.isDone()) return;
        try {
            switch (phase) {
                case SCANNING -> scan(budget.scanCells());
                case BUILDING_ROOMS -> {
                    rooms.step(budget.roomCells());
                    if (rooms.complete()) {
                        phase = Phase.COMPLETE;
                        future.complete(new AcousticTopology(grid, rooms.finish(), borders, portals));
                    }
                }
                default -> {}
            }
        } catch (RuntimeException failure) {
            phase = Phase.FAILED;
            future.completeExceptionally(failure);
        }
    }

    private void scan(int budget) {
        int remaining = budget;
        while (remaining-- > 0 && scanIndex < grid.cellCount()) {
            int index = scanIndex++;
            int x = grid.xAt(index), y = grid.yAt(index), z = grid.zAt(index);
            if (!map.playArea().contains(x, z)) continue;
            mutable.set(x, y, z);
            BlockState state = blockState.apply(mutable);
            AcousticCellType type = classifier.classify(state);
            grid.set(index, type);
            switch (type) {
                case ROOM_BORDER -> borders.add(mutable.immutable());
                case PORTAL -> {
                    if (!state.hasProperty(BlockStateProperties.OPEN)) throw new IllegalStateException("Invalid portal state at " + mutable.toShortString());
                    portals.add(new PortalDescriptor(mutable.immutable(), AcousticClassifier.portalKind(state)));
                }
                default -> {}
            }
        }
        if (scanIndex == grid.cellCount()) {
            rooms = new NightRoomIndexBuilder(grid);
            phase = Phase.BUILDING_ROOMS;
        }
    }

    public void cancel() {
        if (future.isDone()) return;
        phase = Phase.CANCELLED;
        future.completeExceptionally(new CancellationException("Acoustic runtime released"));
    }
}
