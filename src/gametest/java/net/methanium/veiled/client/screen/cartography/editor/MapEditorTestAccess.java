package net.methanium.veiled.client.screen.cartography.editor;

import java.util.Arrays;
import java.util.List;

public final class MapEditorTestAccess {
    private MapEditorTestAccess() {}
    public static List<String> tabs() { return Arrays.stream(MapEditorTab.values()).map(MapEditorTab::translationKey).toList(); }
    public static int contentTop(int width, int height) { return MapEditorLayout.calculate(width, height).content().top(); }
}
