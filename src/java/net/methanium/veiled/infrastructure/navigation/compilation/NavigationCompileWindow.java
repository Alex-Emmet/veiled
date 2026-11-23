package net.methanium.veiled.infrastructure.navigation.compilation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.minecraft.core.SectionPos;
import net.minecraft.world.phys.Vec3;

record NavigationCompileWindow(SectionPos center) {
    // Traversals among sampled columns reach no farther than one page, including downward jumps.
    static final int NEIGHBOR = NavigationPageId.BLOCKS_PER_SIDE;
    private static final int COLLISION_PADDING = 3;

    List<Long> sections(CapturedMapGeometry geometry) {
        var sections = new ArrayList<Long>(27);
        int baseX = center.minBlockX() >> 4;
        int baseY = center.minBlockY() >> 4;
        int baseZ = center.minBlockZ() >> 4;
        int radius = Math.ceilDiv(NEIGHBOR + COLLISION_PADDING, 16);
        for (int x = baseX - radius; x <= baseX + radius; x++) {
            for (int z = baseZ - radius; z <= baseZ + radius; z++) {
                for (int y = baseY - radius; y <= baseY + radius; y++) {
                    long key = SectionPos.asLong(x, y, z);
                    if (geometry.sections().containsKey(key)) sections.add(key);
                }
            }
        }
        sections.sort(Long::compareTo);
        return sections;
    }

    boolean containsColumn(double x, double z) {
        return within(x, center.minBlockX(), NEIGHBOR) && within(z, center.minBlockZ(), NEIGHBOR);
    }

    boolean contains(Vec3 point) {
        return containsColumn(point.x, point.z) && within(point.y, center.minBlockY(), NEIGHBOR);
    }

    int firstSampleY() { return center.minBlockY() - NEIGHBOR; }

    int lastSampleY() { return center.minBlockY() + 16 + NEIGHBOR; }

    boolean owns(Vec3 point) {
        return within(point.x, center.minBlockX(), 0) && within(point.y, center.minBlockY(), 0)
            && within(point.z, center.minBlockZ(), 0);
    }

    private static boolean within(double coordinate, int minimum, int padding) {
        return coordinate >= minimum - padding && coordinate < minimum + 16 + padding;
    }
}
