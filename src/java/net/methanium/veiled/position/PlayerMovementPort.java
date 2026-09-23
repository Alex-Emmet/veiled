package net.methanium.veiled.position;

import java.util.UUID;
import net.methanium.veiled.map.PositionRegion;

public interface PlayerMovementPort {
    boolean online(UUID player);
    boolean inside(UUID player, PositionRegion region);
    void pullToward(UUID player, PositionRegion region, double strength);
    void teleport(UUID player, PositionRegion region);
}
