package net.methanium.veiled.client.voice.geometry;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.performance.WorkSlice;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

/** Incremental bounded capture. All methods belong to the client thread. */
public final class VoiceSceneCapture {
    public record CachedCell(List<AABB> boxes, VoiceGeometrySnapshot.Opening opening, VoiceGeometrySnapshot.Panel panel) {
        public CachedCell(List<AABB> boxes, VoiceGeometrySnapshot.Opening opening) { this(boxes, opening, null); }
        public CachedCell { boxes = List.copyOf(boxes); }
    }
    private final BlockPos origin;
    private final int width, height, depth;
    private List<List<AABB>> cells = new ArrayList<>();
    private List<VoiceGeometrySnapshot.Opening> openings = new ArrayList<>();
    private final java.util.Map<BlockPos, VoiceGeometrySnapshot.Panel> panels = new java.util.HashMap<>();
    private final VoiceGeometryCache sharedCells;
    private boolean dirty, sealed;
    private int completedCells;

    public VoiceSceneCapture(Vec3 speaker, Vec3 listener, int padding, int maximumSpan) {
        this(speaker, listener, padding, maximumSpan, new VoiceGeometryCache(262144));
    }

    public VoiceSceneCapture(Vec3 speaker, Vec3 listener, int padding, int maximumSpan,
                             VoiceGeometryCache sharedCells) {
        this.sharedCells = sharedCells;
        int[] xBounds = bounds(speaker.x, listener.x, padding, maximumSpan);
        int[] yBounds = bounds(speaker.y, listener.y, padding, maximumSpan);
        int[] zBounds = bounds(speaker.z, listener.z, padding, maximumSpan);
        origin = new BlockPos(xBounds[0], yBounds[0], zBounds[0]);
        width = xBounds[1];
        height = yBounds[1];
        depth = zBounds[1];
    }

    private static int[] bounds(double first, double second, int padding, int maximumSpan) {
        int low = (int) Math.floor(Math.min(first, second));
        int high = (int) Math.floor(Math.max(first, second));
        int extent = high - low + 1;
        int size = Math.min(maximumSpan, extent + padding * 2);
        int start = low - padding;
        if (extent <= maximumSpan) start = Math.max(high - size + 1, Math.min(low, start));
        return new int[]{start, size};
    }

    public boolean contains(BlockPos pos) {
        return pos.getX() >= origin.getX() - 1 && pos.getX() <= origin.getX() + width
            && pos.getY() >= origin.getY() - 1 && pos.getY() <= origin.getY() + height
            && pos.getZ() >= origin.getZ() - 1 && pos.getZ() <= origin.getZ() + depth;
    }

    public BlockPos origin() { return origin; }
    public int width() { return width; }
    public int height() { return height; }
    public int depth() { return depth; }
    /** Visited cells, including unloaded cells recorded as unknown. */
    public int capturedCells() { return sealed ? completedCells : cells.size(); }

    public void changed(BlockPos pos) { ensureOpen(); if (contains(pos)) dirty = true; }
    public boolean dirty() { return dirty; }

    public boolean overlapsChunk(int x, int z) {
        return VoiceGeometrySnapshot.overlapsChunk(origin, width, depth, x, z);
    }

    public boolean capture(ClientLevel level, WorkSlice slice) {
        ensureOpen();
        while (cells.size() < width * height * depth && slice.tryAcquire()) {
            int index = cells.size();
            var pos = origin.offset(index % width, index / (width * depth), index / width % depth);
            if (level.isOutsideBuildHeight(pos) || !level.hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) {
                cells.add(null);
                continue;
            }
            var cached = sharedCells.get(pos);
            if (cached == null) {
                var state = level.getBlockState(pos);
                var boxes = state.getCollisionShape(level, pos, CollisionContext.empty()).toAabbs().stream()
                    .map(box -> box.move(pos)).toList();
                VoiceGeometrySnapshot.Opening opening = null;
                if (state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.OPEN)) {
                    boolean xPlane = state.getValue(DoorBlock.FACING).getAxis() == Direction.Axis.X;
                    opening = new VoiceGeometrySnapshot.Opening(pos.immutable(), xPlane);
                }
                VoiceGeometrySnapshot.Panel panel = null;
                boolean closed = state.getBlock() instanceof DoorBlock && !state.getValue(DoorBlock.OPEN)
                    || state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock && !state.getValue(net.minecraft.world.level.block.TrapDoorBlock.OPEN)
                    || state.getBlock() instanceof net.minecraft.world.level.block.FenceGateBlock && !state.getValue(net.minecraft.world.level.block.FenceGateBlock.OPEN);
                if (closed) {
                    var assembly = state.getBlock() instanceof DoorBlock && state.getValue(DoorBlock.HALF)
                        == net.minecraft.world.level.block.state.properties.DoubleBlockHalf.UPPER ? pos.below() : pos;
                    var kind = state.getBlock() instanceof DoorBlock ? VoiceGeometrySnapshot.PanelKind.DOOR
                        : state.getBlock() instanceof net.minecraft.world.level.block.TrapDoorBlock ? VoiceGeometrySnapshot.PanelKind.TRAPDOOR
                        : VoiceGeometrySnapshot.PanelKind.FENCE_GATE;
                    panel = new VoiceGeometrySnapshot.Panel(assembly, kind, boxes);
                }
                cached = new CachedCell(boxes, opening, panel);
                sharedCells.put(pos.immutable(), cached);
            }
            cells.add(cached.boxes());
            if (cached.opening() != null) openings.add(cached.opening());
            if (cached.panel() != null) panels.put(pos.immutable(), cached.panel());
        }
        return cells.size() == width * height * depth;
    }

    public VoiceGeometrySnapshot finish(long revision) {
        ensureOpen();
        if (cells.size() != width * height * depth) throw new IllegalStateException("Incomplete geometry capture");
        completedCells = cells.size();
        var snapshot = VoiceGeometrySnapshot.takeCapturedCells(revision, origin, width, height, depth,
            java.util.Collections.unmodifiableList(cells), java.util.Collections.unmodifiableList(openings), panels);
        sealed = true;
        cells = null;
        openings = null;
        return snapshot;
    }

    private void ensureOpen() { if (sealed) throw new IllegalStateException("Capture already transferred"); }
}
