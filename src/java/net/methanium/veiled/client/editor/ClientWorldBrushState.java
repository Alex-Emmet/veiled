package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.methanium.veiled.network.payload.cartography.WorldBrushStatePayload;

public final class ClientWorldBrushState {
    private static WorldBrushStatePayload state;
    private ClientWorldBrushState() {}
    public static void receive(WorldBrushStatePayload value) { state = value.pageId().isEmpty() ? null : value; }
    public static WorldBrushStatePayload get() {
        var view = ClientMapEditorState.view();
        if (view == null || state != null && !state.sessionId().equals(view.sessionId())) state = null;
        return state;
    }
}
