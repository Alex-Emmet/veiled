package net.methanium.veiled.client.screen.cartography.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.client.screen.widgets.UiRect;

final class LabelOcclusionGrid {
    private static final int CELL_SIZE = 32;
    private final Map<Long, List<UiRect>> cells = new HashMap<>();

    boolean admit(UiRect bounds) {
        int left = Math.floorDiv(bounds.left(), CELL_SIZE);
        int right = Math.floorDiv(bounds.right() - 1, CELL_SIZE);
        int top = Math.floorDiv(bounds.top(), CELL_SIZE);
        int bottom = Math.floorDiv(bounds.bottom() - 1, CELL_SIZE);
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                var labels = cells.get(key(x, y));
                if (labels == null) continue;
                for (var label : labels) {
                    if (bounds.left() < label.right() && bounds.right() > label.left()
                            && bounds.top() < label.bottom() && bounds.bottom() > label.top()) return false;
                }
            }
        }
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                cells.computeIfAbsent(key(x, y), ignored -> new ArrayList<>()).add(bounds);
            }
        }
        return true;
    }

    private static long key(int x, int y) {
        return ((long) x << Integer.SIZE) | Integer.toUnsignedLong(y);
    }
}
