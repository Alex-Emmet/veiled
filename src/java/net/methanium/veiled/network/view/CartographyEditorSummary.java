package net.methanium.veiled.network.view;

import java.util.List;

public record CartographyEditorSummary(boolean configured, String basePageId, List<MapPageSummary> pages, long revision) {
    public CartographyEditorSummary { pages = List.copyOf(pages); }
    public static CartographyEditorSummary unavailable() { return new CartographyEditorSummary(false, "", List.of(), 0); }
}
