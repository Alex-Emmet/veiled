package net.methanium.veiled.infrastructure.navigation.page;

import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.world.phys.Vec3;

public final class NavigationGoalCursor {
    private static final long END = 1L << 60;
    private final int[] minimum;
    private final int[] maximum;
    private NavigationPageId next;

    NavigationGoalCursor(PositionRegion target) {
        this(bounds(target, -1), bounds(target, 1));
    }

    public NavigationGoalCursor(NavigationPageId lower, NavigationPageId upper) {
        minimum = new int[] {lower.x(), lower.z(), lower.y()};
        maximum = new int[] {upper.x(), upper.z(), upper.y()};
        if (lower.x() <= upper.x() && lower.y() <= upper.y() && lower.z() <= upper.z()) next = lower;
    }

    private static NavigationPageId bounds(PositionRegion target, int sign) {
        double radius = sign * target.radius();
        double vertical = sign * target.target().verticalTolerance();
        return NavigationPageId.containing(new Vec3(Math.clamp(target.x() + radius, -30_000_000, 30_000_000),
            Math.clamp(target.y() + vertical, -4096, 4096), Math.clamp(target.z() + radius, -30_000_000, 30_000_000)));
    }

    public NavigationPageId page() { return next; }

    public void advance() { seek(next.value() + 1); }

    public void skipTo(NavigationPageId successor) { seek(successor == null ? END : successor.value()); }

    private void seek(long key) {
        if (key == END) {
            next = null;
            return;
        }

        var id = new NavigationPageId(key);
        var lower = new int[] {id.x() >> 2, id.z() >> 2, id.y() >> 2, id.x() & 3, id.z() & 3, id.y() & 3};
        var chosen = new int[6];
        next = seek(0, true, lower, chosen) ? NavigationPageId.at(chosen[0] * 4 + chosen[3],
            chosen[2] * 4 + chosen[5], chosen[1] * 4 + chosen[4]) : null;
    }

    private boolean seek(int digit, boolean equal, int[] lower, int[] chosen) {
        if (digit == chosen.length) return true;
        int axis = digit % 3;
        int min = digit < 3 ? minimum[axis] >> 2 : Math.max(0, minimum[axis] - chosen[axis] * 4);
        int max = digit < 3 ? maximum[axis] >> 2 : Math.min(3, maximum[axis] - chosen[axis] * 4);
        int value = equal ? Math.max(min, lower[digit]) : min;
        if (value > max) return false;

        chosen[digit] = value;
        if (seek(digit + 1, equal && value == lower[digit], lower, chosen)) return true;
        if (value == max) return false;
        chosen[digit] = value + 1;
        return seek(digit + 1, false, lower, chosen);
    }
}
