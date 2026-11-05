package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.CartographyDefinition;
import net.methanium.veiled.map.cartography.MapPage;
import net.methanium.veiled.map.cartography.MapPageWindow;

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
    String playerX();
    String playerZ();
}
