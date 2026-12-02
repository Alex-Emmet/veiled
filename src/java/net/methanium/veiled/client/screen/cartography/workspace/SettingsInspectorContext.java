package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import java.util.List;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;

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
