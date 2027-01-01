package net.methanium.veiled.client.screen.inventory;

import java.util.ArrayList;
import java.util.List;

final class VeiledActionLayout {
    static final int ACTION_HEIGHT = 20;
    static final int ACTION_GAP = 4;

    private VeiledActionLayout() {}

    // Empty means that at least one whole group does not fit.
    static <T> List<List<T>> paginate(List<T> groups, int availableHeight, java.util.function.ToIntFunction<T> height) {
        var pages = new ArrayList<List<T>>();
        var page = new ArrayList<T>();
        int used = 0;
        for (T group : groups) {
            int size = height.applyAsInt(group);
            if (size > availableHeight) return List.of();
            int gap = page.isEmpty() ? 0 : ACTION_GAP;
            if (used + gap + size > availableHeight) {
                pages.add(List.copyOf(page));
                page.clear();
                used = 0;
                gap = 0;
            }
            page.add(group);
            used += gap + size;
        }
        if (!page.isEmpty()) pages.add(List.copyOf(page));
        return List.copyOf(pages);
    }
}
