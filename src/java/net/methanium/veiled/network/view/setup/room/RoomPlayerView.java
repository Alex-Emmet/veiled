package net.methanium.veiled.network.view.setup.room;

import java.util.UUID;
import net.methanium.veiled.connection.JoinState;

public record RoomPlayerView(UUID playerId, String name, JoinState state, boolean online, boolean included,
        LobbyPresence presence, ReadyState readiness, boolean maySetReady) {}
