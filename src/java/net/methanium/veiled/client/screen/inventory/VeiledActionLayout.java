package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;

final class VeiledActionLayout {
    static final int ACTION_HEIGHT = 20;
    static final int ACTION_GAP = 4;
    static final int CONTEXT_WIDTH = 72;
    static final int CONTEXT_HEIGHT = 20;
    static final int CONTEXT_GAP = 4;
    static final int SECTION_GAP = 6;

    private VeiledActionLayout() {}

    record ActionGrid(UiRect bounds, int pageSize) {}

    // Empty means that at least one whole group needs the compact selector.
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

    static UiRect groupButtonSlot(UiRect bounds, List<ActionButtonGroup> groups, int groupIndex, int buttonIndex) {
        int totalHeight = groups.stream().mapToInt(ActionButtonGroup::height).sum()
            + Math.max(0, groups.size() - 1) * ACTION_GAP;
        int y = bounds.top() + Math.max(0, (bounds.height() - totalHeight) / 2);
        for (int i = 0; i < groupIndex; i++) y += groups.get(i).height() + ACTION_GAP;
        y += buttonIndex * ACTION_HEIGHT;
        return new UiRect(bounds.left(), y, bounds.right(), y + ACTION_HEIGHT);
    }

    static ActionGrid calculateGrid(UiRect rail, int contextCount) {
        int bottom = Math.max(rail.top(), contextTop(rail, contextCount) - SECTION_GAP - 24);
        int top = rail.top() + 24;
        int rows = Math.max(0, (bottom - top + ACTION_GAP) / (ACTION_HEIGHT + ACTION_GAP));
        int capacity = rail.width() < 40 ? 0 : rows;
        return new ActionGrid(new UiRect(rail.left(), top, rail.right(), bottom), capacity);
    }

    static boolean contextFits(UiRect rail, int contextCount) {
        return rail.width() >= CONTEXT_WIDTH && contextTop(rail, contextCount) >= rail.top();
    }

    static int contextTop(UiRect rail, int contextCount) {
        return rail.bottom() - contextCount * CONTEXT_HEIGHT - Math.max(0, contextCount - 1) * CONTEXT_GAP;
    }

    static UiRect contextSlot(UiRect rail, int contextCount, int index) {
        int x = rail.left() + (rail.width() - CONTEXT_WIDTH) / 2;
        int y = contextTop(rail, contextCount) + index * (CONTEXT_HEIGHT + CONTEXT_GAP);
        return new UiRect(x, y, x + CONTEXT_WIDTH, y + CONTEXT_HEIGHT);
    }
}
