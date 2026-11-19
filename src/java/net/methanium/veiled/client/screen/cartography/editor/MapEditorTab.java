package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

enum MapEditorTab {
    LOCATIONS("locations"), PLAY_AREA("play_area"), ORDERING("ordering"), CARTOGRAPHY("cartography"), RULES("rules"), VALIDATION("validation"), SAVE("save");
    private final String id;
    MapEditorTab(String id) { this.id = id; }
    String translationKey() { return "screen.veiled.map_editor.tab." + id; }
}
