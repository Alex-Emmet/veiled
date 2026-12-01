package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPageWindow;

interface PageInspectorContext extends InspectorWidgets {
    MapPage page();
    CartographyDefinition definition();
    CartographyInspectorFields fields();
    long cartographyRevision();
    void checked(Runnable callback);
    void rebuild();
    void confirmResize(MapEditorAction.SetPageDimensions.Mode mode, CartographyInspectorFields.Binding form);
    void confirmPageWindow(MapPageWindow window, boolean discardOutside, CartographyInspectorFields.Binding form);
    void setNewPageId(String pageId);
    boolean submit(MapEditorAction action);
    void startCopy();
    void removePage(MapPage page);
    boolean hasIncomingLinks(String pageId);
    void inspectIncomingLinks(MapPage page);
    void startRedirect(MapPage page);
    int pageIndex(MapPage page);
    int pageCount();
    String playerX();
    String playerZ();
}
