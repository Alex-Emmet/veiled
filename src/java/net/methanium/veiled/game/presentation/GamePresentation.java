package net.methanium.veiled.game.presentation;

import java.util.UUID;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.network.payload.SplashPayload;
import net.minecraft.server.level.ServerPlayer;

public final class GamePresentation {
    private final GameSession session;
    public GamePresentation(GameSession session) { this.session = session; }
    public void setNomineeGlow(UUID id, boolean glowing) {
        ServerPlayer player = session.serverPlayer(id);
        if (player != null) player.setGlowingTag(glowing);
    }
    public void splash(UUID id, String title, String subtitle) { splash(id, title, subtitle, ""); }
    public void splash(UUID id, String title, String subtitle, String argument) {
        ServerPlayer player = session.serverPlayer(id);
        if (player != null) ServerPlayNetworking.send(player, new SplashPayload(title, subtitle, argument,
            Math.toIntExact(session.config().eventSplashTicks())));
    }
    public void splashAll(String title, String subtitle) { splashAll(title, subtitle, ""); }
    public void splashAll(String title, String subtitle, String argument) {
        for (var player : session.players()) splash(player.id(), title, subtitle, argument);
    }
}
