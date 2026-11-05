package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.map.cartography.MapPage;
import net.methanium.veiled.network.view.MapEditorIssueView;

interface SettingsInspectorContext extends InspectorWidgets {
    CartographyDefinition definition();
    MapPage page();
    boolean submit(MapEditorAction action);
    void confirmAction(String key, MapEditorAction action);
    void rebuild();
    void cancelGesture();
    void clearSelection();
    void openLinkGraph();
    List<MapEditorIssueView> issues();
    void focusIssue(MapEditorIssueView issue);
    void previewAtPlayer();
    void selectPreviewPosition();
}
