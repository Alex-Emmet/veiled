package net.methanium.veiled.network.view.cartography;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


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
