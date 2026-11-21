package net.methanium.veiled.position;

import java.util.UUID;
import net.methanium.veiled.map.model.position.PositionRegion;

public interface PlayerMovementPort {
    boolean online(UUID player);
    // Stricter than online: live connection, expected runtime and completed placement.
    boolean readyForContainment(UUID player);
    boolean inside(UUID player, PositionConstraint constraint);
    // Synchronously installs the runtime movement plan; a null state removes it.
    void installPositionState(UUID player, PositionState state);
    // Saves only a pose that the complete current movement plan accepts.
    void rememberValidPosition(UUID player);
    void clearValidPosition(UUID player);
    void restoreLastValidPosition(UUID player, PositionRegion fallback, CorrectionReason reason);
    void teleport(UUID player, PositionRegion region, CorrectionReason reason);
    // Throws unless the actual post-teleport pose satisfies the assignment and its prospective plan.
    void validatePlacement(UUID player, PositionAssignment assignment);
}
