package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.MapEditorAction;

interface InspectorCommands {
    boolean submitAction(MapEditorAction action);
    void confirmAction(String translationKey, MapEditorAction action);
}
