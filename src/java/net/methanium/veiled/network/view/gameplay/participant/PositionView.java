package net.methanium.veiled.network.view.gameplay.participant;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import net.methanium.veiled.map.model.position.PositionKind;

public record PositionView(
    PositionKind kind,
    String levelId,
    double x,
    double y,
    double z,
    double radius,
    long arrivalTicksRemaining,
    boolean atRequiredPosition
) {}
