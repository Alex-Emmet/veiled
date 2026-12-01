package net.methanium.veiled.network.view.cartography;

public record CartographyEditorSummary(boolean configured, String basePageId, int pageCount, long revision,
        boolean unpublished, boolean canUndo, boolean canRedo) {
    public CartographyEditorSummary {
        if (pageCount < 0) throw new IllegalArgumentException("Invalid cartography page count");
    }

    public CartographyEditorSummary(boolean configured, String basePageId, int pageCount, long revision) {
        this(configured, basePageId, pageCount, revision, false, false, false);
    }

    public static CartographyEditorSummary unavailable() {
        return new CartographyEditorSummary(false, "", 0, 0, false, false, false);
    }
}
