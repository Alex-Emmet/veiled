package net.methanium.veiled.game;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;

public interface MatchHost {
    PlayerMovementPort movement();
    long currentTick();
    String playerName(UUID playerId);
    void setDaytime(boolean daytime);
    void initializeParticipant(UUID playerId, PositionRegion house);
    void prepareReconnectedParticipant(UUID playerId);
    void enforceRestrictedInventory(UUID playerId);
    void releaseParticipant(UUID playerId, PositionRegion waitingSpawn);
    MatchPresentation presentation(GameSession session);
    MatchViews views(GameSession session);
}
