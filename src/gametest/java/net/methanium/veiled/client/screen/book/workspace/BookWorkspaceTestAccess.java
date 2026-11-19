package net.methanium.veiled.client.screen.book.workspace;

import java.util.List;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

public final class BookWorkspaceTestAccess {
    private BookWorkspaceTestAccess() {}
    public static BookAndLettersPanel panel(LocalBookAndLetterScreen screen) {
        try {
            var field = net.methanium.veiled.client.screen.book.screen.BookPanelScreen.class.getDeclaredField("panel");
            field.setAccessible(true);
            return (BookAndLettersPanel) field.get(screen);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    @SuppressWarnings("unchecked")
    public static List<LetterModel> models(BookAndLetterScreen<?> screen) throws ReflectiveOperationException {
        var workspace = BookAndLettersPanel.class.getDeclaredField("workspace");
        workspace.setAccessible(true);
        var field = LettersWorkspaceController.class.getDeclaredField("models");
        field.setAccessible(true);
        return (List<LetterModel>) field.get(workspace.get(screen.panel));
    }
}
