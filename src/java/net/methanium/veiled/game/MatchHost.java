package net.methanium.veiled.game;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;
import net.methanium.veiled.position.PlayerMovementPort;

public interface MatchHost {
    PlayerMovementPort movement();
    long currentTick();
    String playerName(UUID playerId);
    void beginEvening();
    void freezeAtMidnight();
    void beginMorning();
    void initializeParticipant(UUID playerId, PositionRegion house);
    void prepareReconnectedParticipant(UUID playerId);
    void enforceRestrictedInventory(UUID playerId);
    void releaseParticipant(UUID playerId);
<<<<<<< HEAD
=======
    String runtimeWorldId();
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    MatchPresentation presentation(GameSession session);
    MatchViews views(GameSession session);
}
