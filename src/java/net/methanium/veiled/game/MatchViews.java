package net.methanium.veiled.game;

import java.util.UUID;

public interface MatchViews {
    void publish(UUID playerId);
    void publishAll();
    void sessionEnded(UUID playerId);
}
