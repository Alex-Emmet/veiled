package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;

import java.util.Map;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.editing.CartographyPaintSource;

interface DrawingInspectorContext extends InspectorWidgets, InspectorCommands {
    long cartographyRevision();
    CartographyPaintSettings paint();
    String toolName();
    boolean gridVisible();
    void toggleGrid();
    void openColorPicker(CartographyPaintSettings.Slot slot);
    void colorSlot(CartographyPaintSettings.Slot slot, int color);
    void assignPalette(String name, int color, CartographyPaintSettings.Slot slot);
    void setEyedropper();
    void setPaintSource(CartographyPaintSource source);
    void addGridOpacity();
    void finishPolygon();
    void cancelPolygon();
    boolean polygonPending();
    Map<String, Integer> palette();
    boolean paletteVisible();
    void setPaletteVisible(boolean visible);
}
