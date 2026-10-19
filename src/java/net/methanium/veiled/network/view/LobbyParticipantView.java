package net.methanium.veiled.network.view;

import java.util.UUID;
import net.methanium.veiled.server.JoinState;

public record LobbyParticipantView(UUID playerId, String name, JoinState state, boolean online, boolean included) {}
