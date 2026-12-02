package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticBounds;
import net.methanium.veiled.map.model.geometry.PlayArea;

public final class AcousticSectionPlan {
    public record Key(int x, int y, int z) {}

    private AcousticSectionPlan() {}

    public static final class Cursor {
        private final PlayArea area;
        private final int minY, minZ, maxX, maxY, maxZ;
        private final long totalSections;
        private int x, y, z;
        private long processed;
        private boolean complete;

        public Cursor(AcousticBounds bounds, PlayArea area) {
            this.area = area;
            x = bounds.minX() >> 4;
            minY = y = bounds.minY() >> 4;
            minZ = z = bounds.minZ() >> 4;
            maxX = bounds.maxX() >> 4;
            maxY = bounds.maxY() >> 4;
            maxZ = bounds.maxZ() >> 4;
            long columns = ((long) maxX - x + 1) * ((long) maxZ - minZ + 1);
            long height = (long) maxY - minY + 1;
            totalSections = columns > Long.MAX_VALUE / height ? -1 : columns * height;
        }

        public Key advance() {
            return advance(peek());
        }

        Key advance(Key key) {
            if (complete) throw new IllegalStateException("Section cursor is complete");
            if (key == null) {
                advanceProgress(maxY - minY + 1L);
                nextColumn();
                return null;
            }
            advanceProgress(1);
            if (y == maxY) nextColumn();
            else y++;
            return key;
        }

        Key peek() {
            return y == minY && !area.intersectsChunk(x, z) ? null : new Key(x, y, z);
        }

        boolean lastInColumn() { return y == maxY; }

        private void advanceProgress(long sections) {
            processed = processed > Long.MAX_VALUE - sections ? Long.MAX_VALUE : processed + sections;
        }

        private void nextColumn() {
            y = minY;
            if (z < maxZ) z++;
            else if (x == maxX) complete = true;
            else {
                z = minZ;
                x++;
            }
        }

        public boolean complete() { return complete; }
        public long processed() { return processed; }
        public long totalSections() { return totalSections; }
    }
}
