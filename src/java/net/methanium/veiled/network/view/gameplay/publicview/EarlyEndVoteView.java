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


public record EarlyEndVoteView(boolean active, boolean canCall, long ticksRemaining) {
    public static EarlyEndVoteView inactive() {
        return new EarlyEndVoteView(false, false, 0);
    }
}
