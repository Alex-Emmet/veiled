package net.methanium.veiled.network.view.gameplay.publicview;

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

public record PublicActionView(
    int round,
    long tick,
    UUID actorId,
    String presentationId,
    PublicActionKind kind,
    AbilityTargetData target
) {}
