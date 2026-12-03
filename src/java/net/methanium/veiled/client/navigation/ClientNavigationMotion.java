package net.methanium.veiled.client.navigation;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;

final class ClientNavigationMotion {
    private LocalPlayer player;
    private ClientLevel level;
    private long contextSequence;
    private long epoch;

    long epoch() { return epoch; }

    boolean observe(LocalPlayer nextPlayer, ClientLevel nextLevel, long nextContextSequence) {
        boolean interrupted = player != null && !continuous(nextPlayer, nextLevel, nextContextSequence);
        if (interrupted) discontinuity();
        if (nextPlayer != null && nextLevel != null) {
            player = nextPlayer;
            level = nextLevel;
            contextSequence = nextContextSequence;
        }
        return interrupted;
    }

    boolean continuous(LocalPlayer nextPlayer, ClientLevel nextLevel, long nextContextSequence) {
        return player != null && player == nextPlayer && level == nextLevel && contextSequence == nextContextSequence;
    }

    void discontinuity() {
        epoch++;
        player = null;
        level = null;
    }
}
