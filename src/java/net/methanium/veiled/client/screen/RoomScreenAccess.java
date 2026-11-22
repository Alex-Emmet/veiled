package net.methanium.veiled.client.screen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupIssuesScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupPublicRulesPreviewScreen;

import net.minecraft.client.gui.screens.Screen;
import net.methanium.veiled.debug.client.DiagnosticWorkload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPreviewProtocol;
import net.methanium.veiled.network.view.reference.PublicReferenceDocument;

public final class RoomScreenAccess {
    private RoomScreenAccess() {}
    public static DiagnosticWorkload childWorkload(Screen screen) {
        if (net.methanium.veiled.client.screen.book.workspace.BookAndLettersPanel.isLetterChild(screen)) return DiagnosticWorkload.LETTERS;
        if (net.methanium.veiled.client.screen.inventory.VeiledScreen.isActionSelector(screen)) return DiagnosticWorkload.ACTION;
        return DiagnosticWorkload.OTHER;
    }
    public static Screen issues(Screen parent) { return new SetupIssuesScreen(parent); }
    public static Screen lobbyStatus(Screen parent) {
        return lobbyStatus(parent, () -> {});
    }
    public static Screen lobbyStatus(Screen parent, Runnable returned) {
        return new net.methanium.veiled.client.screen.setup.room.LobbyStatusScreen(parent, returned);
    }
    public static Screen preview(Screen parent, SetupPreviewProtocol.Result preview) { return new SetupPublicRulesPreviewScreen(parent, preview); }
    public static Screen preview(Screen parent, PublicReferenceDocument document) { return new SetupPublicRulesPreviewScreen(parent, document); }
}
