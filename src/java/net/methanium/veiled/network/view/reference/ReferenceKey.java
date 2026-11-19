package net.methanium.veiled.network.view.reference;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.Objects;
import java.util.UUID;

public record ReferenceKey(UUID roomEpoch, UUID matchId) {
    public ReferenceKey { Objects.requireNonNull(roomEpoch); Objects.requireNonNull(matchId); }
}
