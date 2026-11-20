package net.methanium.veiled.client.onboarding;

import java.util.LinkedHashSet;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.UiRect;

final class OnboardingCaptionLayout {
    private static final int MARGIN = 8;

    private OnboardingCaptionLayout() {}

    static UiRect place(int viewportWidth, int viewportHeight, int width, int height,
            boolean topFirst, List<UiRect> protectedBounds) {
        if (width <= 0 || height <= 0 || width > viewportWidth - 2 * MARGIN || height > viewportHeight - 2 * MARGIN) return null;
        int right = viewportWidth - width - MARGIN;
        int bottom = viewportHeight - height - MARGIN;
        var columns = new LinkedHashSet<Integer>();
        columns.add((viewportWidth - width) / 2);
        columns.add(MARGIN);
        columns.add(right);
        var rows = new LinkedHashSet<Integer>();
        rows.add(MARGIN);
        rows.add(bottom);
        for (var bounds : protectedBounds) {
            columns.add(Math.clamp(bounds.left() - width, MARGIN, right));
            columns.add(Math.clamp(bounds.right(), MARGIN, right));
            rows.add(Math.clamp(bounds.top() - height, MARGIN, bottom));
            rows.add(Math.clamp(bounds.bottom(), MARGIN, bottom));
        }
        var positions = topFirst ? rows.stream().sorted() : rows.stream().sorted(java.util.Comparator.reverseOrder());
        return positions.flatMap(top -> columns.stream().map(left -> new UiRect(left, top, left + width, top + height)))
            .filter(candidate -> protectedBounds.stream().noneMatch(bounds -> overlaps(candidate, bounds)))
            .findFirst().orElse(null);
    }

    private static boolean overlaps(UiRect first, UiRect second) {
        return second.width() > 0 && second.height() > 0 && first.left() < second.right() && first.right() > second.left()
            && first.top() < second.bottom() && first.bottom() > second.top();
    }
}
