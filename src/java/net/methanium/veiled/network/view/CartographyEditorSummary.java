package net.methanium.veiled.network.view;

import java.util.List;

public record CartographyEditorSummary(boolean configured, String basePageId, List<MapPageSummary> pages, long revision, boolean unpublished,
        boolean canUndo, boolean canRedo) {
    public CartographyEditorSummary { pages = List.copyOf(pages); }
    public CartographyEditorSummary(boolean configured, String basePageId, List<MapPageSummary> pages, long revision) {
        this(configured, basePageId, pages, revision, false, false, false);
    }
    public CartographyEditorSummary(boolean configured, String basePageId, List<MapPageSummary> pages, long revision, boolean unpublished) {
        this(configured, basePageId, pages, revision, unpublished, false, false);
    }
    public static CartographyEditorSummary unavailable() { return new CartographyEditorSummary(false, "", List.of(), 0, false, false, false); }
}
