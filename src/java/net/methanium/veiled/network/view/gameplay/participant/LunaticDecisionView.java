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


import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

public record LunaticDecisionView(UUID observationId, UUID sourcePlayer, int round, long revision,
        String apparentAbilityId, String actionNameKey, String presentationId, NightDecisionState state,
        boolean locked, AbilityTargetData target, List<UUID> killBadgeTargets) {
    public LunaticDecisionView { killBadgeTargets = List.copyOf(killBadgeTargets); }
}
