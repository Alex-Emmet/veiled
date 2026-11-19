package net.methanium.veiled.position;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;

public interface PlayerMovementPort {
    boolean online(UUID player);
    boolean inside(UUID player, PositionConstraint constraint);
    void rememberValidPosition(UUID player);
    void clearValidPosition(UUID player);
    void restoreLastValidPosition(UUID player, PositionRegion fallback, CorrectionReason reason);
    void pullTowardPosition(UUID player, PositionRegion fallback, CorrectionReason reason);
    void teleport(UUID player, PositionRegion region, CorrectionReason reason);
}
