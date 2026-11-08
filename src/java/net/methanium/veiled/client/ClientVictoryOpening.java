package net.methanium.veiled.client;

import java.util.UUID;

import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.screen.BookAndLetterScreen;
import net.methanium.veiled.client.screen.LetterKind;

public final class ClientVictoryOpening {
    private static UUID pendingMatch;

    private ClientVictoryOpening() {}

    public static void request(UUID matchId, Minecraft client) {
        pendingMatch = matchId;
        tryOpen(client);
    }

    public static void tryOpen(Minecraft client) {
        if (pendingMatch == null) return;
        if (ClientGameState.view() != null) {
            pendingMatch = null;
            return;
        }
        if (ClientGameState.lastResult() == null || ClientBookReferenceState.viewForMatch(pendingMatch) == null
                || ClientBookReferenceState.viewForMatch(null) == null || client.player == null) return;
        pendingMatch = null;
        if (net.methanium.veiled.client.screen.RoomNavigation.required()) {
            net.methanium.veiled.client.screen.RoomNavigation.openResult();
            return;
        }
        client.gui.setScreen(new BookAndLetterScreen(client.player, null, LetterKind.SUMMARY));
    }

    public static void clear() { pendingMatch = null; }
}
