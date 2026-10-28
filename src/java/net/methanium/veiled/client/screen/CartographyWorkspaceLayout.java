package net.methanium.veiled.client.screen;

/** Compact layouts show one switchable side panel, never three squeezed columns. */
public record CartographyWorkspaceLayout(UiRect canvas, UiRect pages, UiRect inspector, UiRect footer) {
    public static CartographyWorkspaceLayout calculate(int width, int height, boolean showPages, boolean showInspector) {
        int top = 82, bottom = Math.max(top + 24, height - 26);
        boolean wide = width >= 700;
        int pageWidth = wide ? 144 : Math.min(152, width / 2);
        int inspectorWidth = wide ? 192 : Math.min(172, width / 2);
        UiRect pages = wide || showPages ? new UiRect(6, top, 6 + pageWidth, bottom) : null;
        UiRect inspector = wide || showInspector && !showPages ? new UiRect(width - inspectorWidth - 6, top, width - 6, bottom) : null;
        int left = pages == null ? 6 : pages.right() + 6, right = inspector == null ? width - 6 : inspector.left() - 6;
        return new CartographyWorkspaceLayout(new UiRect(left, top, right, bottom), pages, inspector,
            new UiRect(6, height - 22, width - 6, height - 4));
    }
}
