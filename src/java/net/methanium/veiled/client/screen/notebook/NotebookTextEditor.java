package net.methanium.veiled.client.screen.notebook;

import net.methanium.veiled.client.notebook.ClientNotebookSession.Draft.ViewState;
import net.methanium.veiled.mixin.client.notebook.MultiLineEditBoxAccessor;
import net.methanium.veiled.mixin.client.notebook.MultilineTextFieldAccessor;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.Whence;

public final class NotebookTextEditor {
    private NotebookTextEditor() {}

    public static ViewState capture(MultiLineEditBox editor) {
        var field = ((MultiLineEditBoxAccessor) editor).veiled$textField();
        int cursor = field.cursor();
        int anchor = ((MultilineTextFieldAccessor) field).veiled$selectCursor();
        return new ViewState(cursor, anchor, editor.scrollAmount(), editor.isFocused());
    }

    public static void restore(MultiLineEditBox editor, ViewState state) {
        if (state == null) return;
        var field = ((MultiLineEditBoxAccessor) editor).veiled$textField();
        field.setSelecting(false);
        field.seekCursor(Whence.ABSOLUTE, state.anchor());
        field.setSelecting(true);
        field.seekCursor(Whence.ABSOLUTE, state.cursor());
        field.setSelecting(false);
        editor.setScrollAmount(state.scroll());
    }
}
