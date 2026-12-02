package net.methanium.veiled.client.item;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.session.ClientAudienceState;
import net.methanium.veiled.client.session.ClientGameState;
import net.minecraft.client.Minecraft;

public final class ClientMatchItemControls {
    private ClientMatchItemControls() {}

    public static boolean active() {
        var client = Minecraft.getInstance();
        return client.player != null && client.level != null
            && (ClientGameState.inGame() || ClientAudienceState.inMatchDimension());
    }
}
