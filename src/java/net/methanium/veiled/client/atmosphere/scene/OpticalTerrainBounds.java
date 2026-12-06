package net.methanium.veiled.client.atmosphere.scene;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;

record OpticalTerrainBounds(int minX, int maxX, int minY, int maxY, int minZ, int maxZ) {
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

    int size() {
        return (maxX - minX + 1) * Math.max(0, maxY - minY + 1) * (maxZ - minZ + 1);
    }
}
