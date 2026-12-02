package net.methanium.veiled.network.view.setup.room;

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

public record ReadyToken(UUID roomEpoch, long waitingCycle, long selectionRevision, long publicRulesRevision, long rosterRevision) {
    public ReadyToken {
        java.util.Objects.requireNonNull(roomEpoch);
        if (waitingCycle<0 || selectionRevision<0 || publicRulesRevision<0 || rosterRevision<0)
            throw new IllegalArgumentException("Negative readiness revision");
    }
}
