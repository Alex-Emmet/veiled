package net.methanium.veiled.navigation;

import java.util.concurrent.CancellationException;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;

/** Discovers support heights once, using precisely the compiler's detached collision interpretation. */
public final class NavigationSurfaceScanner {
    private NavigationSurfaceScanner() {}

    static NavigationColumnIndex scan(CapturedMapGeometry geometry, NavigationCollisionSnapshot collision) {
        var result = new NavigationColumnIndex();
        var area = geometry.definition().playArea();
        for (long key : geometry.sections().keySet().stream().sorted().toList()) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            var section = SectionPos.of(key);
            geometry.sections().get(key).forEachState((x, y, z, raw) -> {
                if (raw.isAir()) return;
                var pos = new BlockPos(section.minBlockX() + x, section.minBlockY() + y, section.minBlockZ() + z);
                if (pos.getX() + 2 < area.centerX() - area.radius() || pos.getX() - 1 > area.centerX() + area.radius()
                        || pos.getZ() + 2 < area.centerZ() - area.radius() || pos.getZ() - 1 > area.centerZ() + area.radius()) return;
                for (var box : collision.supportShapes(pos)) {
                    if (box.maxY < geometry.getMinY() + .01 || box.maxY > geometry.getMinY() + geometry.getHeight() - 1.81) continue;
                    // A player's support box extends .3 blocks beyond its center. Include boundary samples.
                    for (int sx = (int) Math.ceil((box.minX - .3) * 2); sx <= (int) Math.floor((box.maxX + .3) * 2); sx++)
                        for (int sz = (int) Math.ceil((box.minZ - .3) * 2); sz <= (int) Math.floor((box.maxZ + .3) * 2); sz++)
                            if (area.contains(sx / 2.0, sz / 2.0)) result.add(sx / 2.0, sz / 2.0, box.maxY);
                }
            });
        }
        return result;
    }
}
