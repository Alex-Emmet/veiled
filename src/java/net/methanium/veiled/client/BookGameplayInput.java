package net.methanium.veiled.client;

import net.methanium.veiled.client.screen.book.BookWorkspaceToken;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.voice.SvcClientUiAdapter;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;

public final class BookGameplayInput {
    private BookGameplayInput() {}

    public static boolean eligible(Screen screen) {
        var client = Minecraft.getInstance();
        var view = ClientGameState.view();
        var room = ClientRoomState.view();
        return screen != null && client.player != null && view != null
            && view.selfId().equals(client.player.getUUID()) && !ClientAudienceState.observing()
            && !RoomNavigation.required() && room != null && room.surface() == PlayerSurface.ACTIVE_PARTICIPANT
            && view.matchId().equals(room.matchId()) && BookWorkspaceToken.of(screen) != null;
    }
    public static boolean reserves(Screen screen, KeyEvent event) {
        return eligible(screen) && !MenuInputCapture.captured(screen) && VeiledKeyMappings.isGameplayShortcut(event);
    }
    public static boolean reserves(Screen screen, MouseButtonEvent event) {
        return eligible(screen) && !MenuInputCapture.captured(screen) && VeiledKeyMappings.isHandGestureShortcut(event);
    }
    public static boolean permits(Screen screen, KeyEvent event) {
        return reserves(screen, event) && !SvcClientUiAdapter.matches(event, screen);
    }
    public static boolean permits(Screen screen, MouseButtonEvent event) {
        return reserves(screen, event) && !SvcClientUiAdapter.matches(event, screen);
    }
}
