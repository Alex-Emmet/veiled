package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

/** Narrow layouts share one sidebar. Wide layouts keep page navigation beside the inspector. */
public record CartographyWorkspaceLayout(UiRect canvas, UiRect pages, UiRect inspector, UiRect footer) {
    public static CartographyWorkspaceLayout calculate(int width, int height, boolean showPages, boolean showInspector) {
        int top = 82, bottom = Math.max(top + 24, height - 26);
        boolean threePanel = width >= 980;
        int pageWidth = threePanel ? 160 : Math.min(152, width / 2);
        int inspectorWidth = threePanel ? 220 : Math.min(172, width / 2);
        UiRect pages = showPages
            ? new UiRect(width - pageWidth - (threePanel && showInspector ? inspectorWidth + 18 : 6), top,
                width - (threePanel && showInspector ? inspectorWidth + 12 : 6), bottom) : null;
        UiRect inspector = showInspector && (threePanel || !showPages)
            ? new UiRect(width - inspectorWidth - 6, top, width - 6, bottom) : null;
        int left = 6, right = pages != null ? pages.left() - 6 : inspector == null ? width - 6 : inspector.left() - 6;
        return new CartographyWorkspaceLayout(new UiRect(left, top, right, bottom), pages, inspector,
            new UiRect(6, height - 22, width - 6, height - 4));
    }
}
