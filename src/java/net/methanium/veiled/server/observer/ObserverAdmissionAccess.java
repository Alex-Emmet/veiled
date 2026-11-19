package net.methanium.veiled.server.observer;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public interface ObserverAdmissionAccess {
    record ActiveMatch(GameSession session, ServerLevel level, PositionRegion spawn) {}

    GameSession requireSession();
    ActiveMatch activeMatch();
    boolean hasWorkspace(UUID playerId);
}
