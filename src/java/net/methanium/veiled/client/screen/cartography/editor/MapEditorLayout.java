package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

record MapEditorLayout(UiRect header, UiRect tabs, UiRect content, UiRect footer) {
    static MapEditorLayout calculate(int width, int height) {
        int columns = width < 480 ? 4 : MapEditorTab.values().length;
        int tabsBottom = 42 + (MapEditorTab.values().length + columns - 1) / columns * 24;
        return new MapEditorLayout(new UiRect(8, 8, width - 8, 42),
            new UiRect(8, 42, width - 8, tabsBottom),
            new UiRect(8, tabsBottom + 4, width - 8, height - 40),
            new UiRect(8, height - 36, width - 8, height - 4));
    }
}
