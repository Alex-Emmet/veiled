package net.methanium.veiled.map;

import net.minecraft.util.Mth;

public record VerticalPlayBounds(int minY, int maxY) {
    public static final int DEFAULT_MARGIN = 10;

    public VerticalPlayBounds {
        if (maxY < minY) throw new IllegalArgumentException("maxY must be >= minY");
    }

    public boolean contains(double y) {
        return y >= minY && y <= maxY + 1.0;
    }

    public boolean contains(PositionRegion region) {
        if (region == null) return true;
        double tolerance = region.target().verticalTolerance();
        return region.y() - tolerance >= minY && region.y() + tolerance <= maxY + 1.0;
    }

    public VerticalPlayBounds expandedTo(double y) {
        int blockY = Mth.floor(y);
        return new VerticalPlayBounds(Math.min(minY, blockY - DEFAULT_MARGIN),
            Math.max(maxY, blockY + DEFAULT_MARGIN));
    }

    public VerticalPlayBounds union(VerticalPlayBounds other) {
        return new VerticalPlayBounds(Math.min(minY, other.minY), Math.max(maxY, other.maxY));
    }

    public VerticalPlayBounds clampedTo(int worldMinY, int worldMaxY) {
        return new VerticalPlayBounds(Mth.clamp(minY, worldMinY, worldMaxY),
            Mth.clamp(maxY, worldMinY, worldMaxY));
    }

    public static VerticalPlayBounds aroundPositions(PositionRegion spawn, PositionRegion meeting,
            java.util.List<PlayerSlot> slots, java.util.List<PositionRegion> executions) {
        var positions = new java.util.ArrayList<PositionRegion>();
        positions.add(spawn);
        positions.add(meeting);
        if (slots != null) for (PlayerSlot slot : slots) {
            if (slot == null) continue;
            positions.add(slot.house());
            positions.add(slot.meetingSeat());
        }
        if (executions != null) positions.addAll(executions);
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (PositionRegion region : positions) {
            if (region == null) continue;
            int y = Mth.floor(region.y());
            min = Math.min(min, y);
            max = Math.max(max, y);
        }
        if (min == Integer.MAX_VALUE) min = max = 0;
        return new VerticalPlayBounds(min - DEFAULT_MARGIN, max + DEFAULT_MARGIN);
    }
}
