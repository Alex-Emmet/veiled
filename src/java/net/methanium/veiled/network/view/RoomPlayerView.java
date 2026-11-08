package net.methanium.veiled.network.view;

import java.util.UUID;
import net.methanium.veiled.server.JoinState;

public record RoomPlayerView(UUID playerId, String name, JoinState state, boolean online, boolean included,
        boolean waitingVoice, boolean ready) {}
