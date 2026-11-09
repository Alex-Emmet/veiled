package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.action.NightDecisionState;

public record LunaticDecisionView(UUID observationId, UUID sourcePlayer, int round, long revision,
        String apparentAbilityId, String actionNameKey, String presentationId, NightDecisionState state,
        boolean locked, AbilityTargetData target, List<UUID> killBadgeTargets) {
    public LunaticDecisionView { killBadgeTargets = List.copyOf(killBadgeTargets); }
}
