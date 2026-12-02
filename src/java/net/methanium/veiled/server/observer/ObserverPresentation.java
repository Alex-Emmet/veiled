package net.methanium.veiled.server.observer;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;

public interface ObserverPresentation {
    void prepareVisibility(UUID playerId);
    void finishVisibilityPreparation(UUID playerId);
    void publishTabs(boolean force);
    void sendTabs(ServerPlayer player);
}
