package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

public final class MapEditorInteraction {
    private MapEditorInteraction() {}

    public static boolean consumesUse(boolean editorOpen, boolean pointing, boolean targetSelected,
            boolean correctWorld, boolean screenOpen) {
        return editorOpen && pointing && targetSelected && correctWorld && !screenOpen;
    }
}
