package net.methanium.veiled.client.voice.geometry;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

/** A compact detached voxel index. Null cells are unknown, empty lists are known air. */
public final class VoiceGeometrySnapshot {
    public record Opening(BlockPos cell, boolean xPlane) {}
    public enum PanelKind { DOOR, TRAPDOOR, FENCE_GATE }
    public record Panel(BlockPos assembly, PanelKind kind, List<AABB> boxes) {
        public Panel { assembly = assembly.immutable(); java.util.Objects.requireNonNull(kind); boxes = List.copyOf(boxes); }
    }
    private final long revision;
    private final BlockPos origin;
    private final int width, height, depth;
    private final List<List<AABB>> cells;
    private final List<Opening> openings;
    private final java.util.Map<BlockPos, Panel> panels;

    public VoiceGeometrySnapshot(long revision, BlockPos origin, int width, int height, int depth,
                                 List<List<AABB>> cells, List<Opening> openings) {
        this(revision, origin, width, height, depth, cells, openings, java.util.Map.of(), false);
    }

    public VoiceGeometrySnapshot(long revision, BlockPos origin, int width, int height, int depth,
            List<List<AABB>> cells, List<Opening> openings, java.util.Map<BlockPos, Panel> panels) {
        this(revision, origin, width, height, depth, cells, openings, panels, false);
    }

    static VoiceGeometrySnapshot takeCapturedCells(long revision, BlockPos origin, int width, int height, int depth,
                                                    List<List<AABB>> cells, List<Opening> openings, java.util.Map<BlockPos, Panel> panels) {
        return new VoiceGeometrySnapshot(revision, origin, width, height, depth, cells, openings, panels, true);
    }

    private VoiceGeometrySnapshot(long revision, BlockPos origin, int width, int height, int depth,
                                  List<List<AABB>> cells, List<Opening> openings, java.util.Map<BlockPos, Panel> panels, boolean transferred) {
        if (width <= 0 || height <= 0 || depth <= 0 || cells.size() != width * height * depth)
            throw new IllegalArgumentException("Invalid geometry dimensions");
        this.panels = java.util.Map.copyOf(panels);
        this.revision = revision;
        this.origin = origin.immutable();
        this.width = width;
        this.height = height;
        this.depth = depth;
        if (transferred) {
            this.cells = cells;
            this.openings = openings;
        } else {
            var copy = new java.util.ArrayList<List<AABB>>(cells.size());
            for (var cell : cells) copy.add(cell == null ? null : List.copyOf(cell));
            this.cells = java.util.Collections.unmodifiableList(copy);
            this.openings = List.copyOf(openings);
        }
    }

    public long revision() { return revision; }
    public BlockPos origin() { return origin; }
    public int width() { return width; }
    public int height() { return height; }
    public int depth() { return depth; }
    public List<Opening> openings() { return openings; }
    public List<AABB> boxes(int x, int y, int z) {
        x -= origin.getX(); y -= origin.getY(); z -= origin.getZ();
        if (x < 0 || y < 0 || z < 0 || x >= width || y >= height || z >= depth) return null;
        return cells.get((y * depth + z) * width + x);
    }

    public Panel panel(int x, int y, int z) { return panels.get(new BlockPos(x, y, z)); }

    public boolean contains(BlockPos pos) {
        return contains(pos.getX(), pos.getY(), pos.getZ());
    }

    boolean contains(int x, int y, int z) {
        return x >= origin.getX() && x < origin.getX() + width
            && y >= origin.getY() && y < origin.getY() + height
            && z >= origin.getZ() && z < origin.getZ() + depth;
    }

    public boolean overlapsChunk(int x, int z) {
        return overlapsChunk(origin, width, depth, x, z);
    }

    static boolean overlapsChunk(BlockPos origin, int width, int depth, int x, int z) {
        return (x << 4) <= origin.getX() + width && (x << 4) + 15 >= origin.getX() - 1
            && (z << 4) <= origin.getZ() + depth && (z << 4) + 15 >= origin.getZ() - 1;
    }
}
