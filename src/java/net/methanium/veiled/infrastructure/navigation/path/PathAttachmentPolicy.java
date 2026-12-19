package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.infrastructure.navigation.page.NavigationGoalCursor;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.minecraft.world.phys.Vec3;

record PathAttachmentPolicy(double horizontal, double vertical, double maxCost, int labels, int frontier,
        int batchSize, int cumulativeWork) {
    static final PathAttachmentPolicy DEFAULT = new PathAttachmentPolicy(24, 5, 40, 20_000, 40_000, 5, 400_000);

    NavigationGoalCursor pages(Vec3 origin) {
        return new NavigationGoalCursor(NavigationPageId.containing(origin.add(-horizontal, -vertical, -horizontal)),
            NavigationPageId.containing(origin.add(horizontal, vertical, horizontal)));
    }

    boolean contains(Vec3 origin, Vec3 point) {
        return Math.abs(origin.x - point.x) <= horizontal && Math.abs(origin.z - point.z) <= horizontal
            && Math.abs(origin.y - point.y) <= vertical;
    }

    PathAttachmentPolicy {
        if (!Double.isFinite(horizontal) || horizontal <= 0 || !Double.isFinite(vertical) || vertical <= 0
                || !Double.isFinite(maxCost) || maxCost <= 0 || labels <= 0 || frontier <= 0
                || batchSize <= 0 || cumulativeWork <= 0)
            throw new IllegalArgumentException("Invalid path attachment policy");
    }
}
