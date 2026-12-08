package net.methanium.veiled.client.atmosphere.scene;

import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.methanium.veiled.client.atmosphere.RendererContract;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import org.joml.Vector3i;

record OpticalTerrainBounds(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
    private static final int SIZE = RendererContract.SCENE_TILE_SIZE;

    static OpticalTerrainBounds around(int x, int y, int z, int extent, ClientLevel level) {
        int originX = x - extent / 2, originY = y - extent / 2, originZ = z - extent / 2;
        return new OpticalTerrainBounds(originX >> 4, (originX + extent - 1) >> 4,
            Math.max(originY >> 4, level.getMinSectionY()),
            Math.min((originY + extent - 1) >> 4, level.getMaxSectionY()),
            originZ >> 4, (originZ + extent - 1) >> 4);
    }

    boolean contains(long section) {
        return contains(SectionPos.x(section), SectionPos.y(section), SectionPos.z(section));
    }

    boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    void prioritize(ClientLevel level, Vector3i center, LongArrayList missing, LongSet preferred, LongSet pending) {
        preferred.clear();
        for (int i = 0; i < missing.size(); i++) {
            long key = missing.getLong(i);
            if (ClientOpticalCaptureHints.prefers(level, key)) preferred.add(key);
        }
        missing.sort((long first, long second) -> {
            int coverage = Boolean.compare(contains(second), contains(first));
            if (coverage != 0) return coverage;

            int partial = Boolean.compare(pending.contains(second), pending.contains(first));
            if (partial != 0) return partial;

            int firstDistance = distanceSquared(first, center.x, center.y, center.z);
            int secondDistance = distanceSquared(second, center.x, center.y, center.z);
            int firstBand = firstDistance / (SIZE * SIZE), secondBand = secondDistance / (SIZE * SIZE);
            if (firstBand == secondBand && firstBand > 0) {
                int evidence = Boolean.compare(preferred.contains(second), preferred.contains(first));
                if (evidence != 0) return evidence;
            }
            return Integer.compare(firstDistance, secondDistance);
        });
    }

    private static int distanceSquared(long section, int x, int y, int z) {
        int dx = SectionPos.x(section) * SIZE + SIZE / 2 - x;
        int dy = SectionPos.y(section) * SIZE + SIZE / 2 - y;
        int dz = SectionPos.z(section) * SIZE + SIZE / 2 - z;
        return dx * dx + dy * dy + dz * dz;
    }

    int size() {
        return (maxX - minX + 1) * Math.max(0, maxY - minY + 1) * (maxZ - minZ + 1);
    }
}
