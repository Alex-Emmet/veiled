package net.methanium.veiled.game;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;

public interface MatchHost {
    PlayerMovementPort movement();
    long currentTick();
    String playerName(UUID playerId);
    void beginEvening();
    default void pauseWorldTime() {}
    default void resumeWorldTime() {}
    void freezeAtMidnight();
    void beginMorning();
    void initializeParticipant(UUID playerId, PositionRegion house);
    void prepareReconnectedParticipant(UUID playerId);
    void enforceRestrictedInventory(UUID playerId);
    void releaseParticipant(UUID playerId);
    String runtimeWorldId();
    MatchPresentation presentation(GameSession session);
    MatchViews views(GameSession session);
}
