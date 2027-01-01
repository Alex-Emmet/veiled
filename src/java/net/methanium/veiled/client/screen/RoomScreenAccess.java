package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.debug.client.DiagnosticWorkload;

public final class RoomScreenAccess {
    private RoomScreenAccess() {}
    public static DiagnosticWorkload childWorkload(Screen screen) {
        if (net.methanium.veiled.client.screen.book.workspace.BookAndLettersPanel.isLetterChild(screen)) return DiagnosticWorkload.LETTERS;
        if (net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)) return DiagnosticWorkload.ACTION;
        return DiagnosticWorkload.OTHER;
    }
    public static Screen lobbyStatus(Screen parent) {
        return lobbyStatus(parent, () -> {});
    }
    public static Screen lobbyStatus(Screen parent, Runnable returned) {
        return new net.methanium.veiled.client.screen.setup.room.LobbyStatusScreen(parent, returned);
    }
}
