package net.methanium.veiled.server.observer;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

public interface ObserverTransitions {
    void leaveScene(ServerPlayer player);
    void beginWaitingPlacement(UUID playerId);
    void observerActivated(ServerPlayer player);
    void prepareWaitingPlayer(ServerPlayer player);
}
