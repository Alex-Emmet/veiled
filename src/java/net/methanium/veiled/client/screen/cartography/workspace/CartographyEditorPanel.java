package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.UUID;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

abstract class CartographyEditorPanel extends Screen {
    final UUID editorSession;
    private Screen back;

    public final void returnTo(Screen screen) { back = screen; }
    long documentRevision() { return ClientMapEditorState.cartographyWorkspace().formDraft(); }
    void documentRevision(long revision) { ClientMapEditorState.cartographyWorkspace().formDraft(revision); }

    CartographyEditorPanel(String title, Screen back) {
        super(Component.translatable(title)); this.back = back;
        var view = ClientMapEditorState.view();
        editorSession = view == null ? null : view.sessionId(); documentRevision(view == null ? -1 : view.draftRevision());
    }
    final boolean submit(MapEditorAction action) {
        return submitTracked(action) != null;
    }
    final net.methanium.veiled.client.editor.CartographyEditClient.SubmissionTicket submitTracked(MapEditorAction action) {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(editorSession) || view.draftRevision() != documentRevision() || view.saving()) {
            net.methanium.veiled.client.hud.ClientUiState.showError("cartography", title,
                Component.translatable("error.veiled.map.editor_action_stale"), java.util.List.of());
            return null;
        }
        return net.methanium.veiled.client.editor.CartographyEditClient.trackedSubmit(action);
    }
    @Override public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(editorSession)) minecraft.gui.setScreen(null);
    }
    @Override public void onClose() {
        var view = ClientMapEditorState.view();
        minecraft.gui.setScreen(view != null && view.sessionId().equals(editorSession) ? back : null);
    }
    @Override public boolean isPauseScreen() { return false; }
}
