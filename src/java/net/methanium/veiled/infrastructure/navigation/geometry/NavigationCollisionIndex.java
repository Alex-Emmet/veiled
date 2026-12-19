package net.methanium.veiled.infrastructure.navigation.geometry;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Collections;
import java.util.List;
import java.util.function.LongConsumer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;

final class NavigationCollisionIndex {
    private static final int CELL_SIZE = 2;
    private static final int CELL_LIMIT = 512;

    private record Cells(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        static Cells within(AABB box) {
            var cells = new Cells(cell(box.minX), cell(box.minY), cell(box.minZ),
                cell(box.maxX), cell(box.maxY), cell(box.maxZ));
            if (cells.minX < -(1 << 25) || cells.maxX >= 1 << 25 || cells.minZ < -(1 << 25)
                    || cells.maxZ >= 1 << 25 || cells.minY < -(1 << 11) || cells.maxY >= 1 << 11)
                return null;
            int width = cells.maxX - cells.minX + 1;
            int height = cells.maxY - cells.minY + 1;
            int depth = cells.maxZ - cells.minZ + 1;
            if (width > CELL_LIMIT || height > CELL_LIMIT || depth > CELL_LIMIT) return null;
            return width * height * depth > CELL_LIMIT ? null : cells;
        }

        private static int cell(double axis) { return (int) Math.floor(axis / CELL_SIZE); }

        void visit(LongConsumer visitor) {
            for (int x = minX; x <= maxX; x++) {
                for (int y = minY; y <= maxY; y++) {
                    for (int z = minZ; z <= maxZ; z++) visitor.accept(BlockPos.asLong(x, y, z));
                }
            }
        }
    }

    private final List<AABB> boxes;
    private final Long2ObjectOpenHashMap<int[]> byCell;

    private NavigationCollisionIndex(List<AABB> boxes, Long2ObjectOpenHashMap<int[]> byCell) {
        this.boxes = boxes;
        this.byCell = byCell;
    }

    static NavigationCollisionIndex build(List<AABB> boxes) {
        if (boxes.size() <= 8) return null;
        var cells = new Long2ObjectOpenHashMap<IntArrayList>();
        for (int ordinal = 0; ordinal < boxes.size(); ordinal++) {
            var bounds = Cells.within(boxes.get(ordinal));
            if (bounds == null) return null;
            int index = ordinal;
            bounds.visit(key -> cells.computeIfAbsent(key, ignored -> new IntArrayList()).add(index));
        }
        var packed = new Long2ObjectOpenHashMap<int[]>(cells.size());
        for (var entry : cells.long2ObjectEntrySet()) packed.put(entry.getLongKey(), entry.getValue().toIntArray());
        return new NavigationCollisionIndex(boxes, packed);
    }

    List<AABB> intersecting(AABB query) {
        var bounds = Cells.within(query);
        if (bounds == null) return boxes.stream().filter(box -> box.intersects(query)).toList();
        var candidates = new BitSet();
        bounds.visit(key -> {
            var entries = byCell.get(key);
            if (entries != null) for (int ordinal : entries) candidates.set(ordinal);
        });
        if (candidates.isEmpty()) return List.of();
        var result = new ArrayList<AABB>();
        for (int i = candidates.nextSetBit(0); i >= 0; i = candidates.nextSetBit(i + 1)) {
            var box = boxes.get(i);
            if (box.intersects(query)) result.add(box);
        }
        return Collections.unmodifiableList(result);
    }
}
