package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.minecraft.client.gui.components.EditBox;

interface WorldBrushInspectorContext extends InspectorWidgets {
    MapPage page();
    CartographyPaintSettings paintSettings();
    String brushDiameter();
    int playerBlockY();
    boolean worldBrushActive();
    void startWorldBrush(MapEditorAction action);
    void openBrushColor(CartographyPaintSettings.Slot slot);
    EditBox localField(String key, String initial, int maxLength, java.util.function.Predicate<String> validator);
    String value(String key);
    int number(String key);
    void checked(Runnable callback);
    void rebuild();
}
