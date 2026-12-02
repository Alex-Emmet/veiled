package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.authoring.MapEditorAction;

interface InspectorCommands {
    boolean submitAction(MapEditorAction action);
    void confirmAction(String translationKey, MapEditorAction action);
}
