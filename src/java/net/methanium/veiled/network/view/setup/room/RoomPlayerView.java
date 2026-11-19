package net.methanium.veiled.network.view.setup.room;

import net.methanium.veiled.server.connection.*;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.UUID;
import net.methanium.veiled.server.connection.JoinState;

public record RoomPlayerView(UUID playerId, String name, JoinState state, boolean online, boolean included,
        boolean waitingVoice, boolean ready) {}
