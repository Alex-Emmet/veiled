package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.information.GrimoireMark;

public record GrimoireOpportunityRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, List<GrimoireMark> projections, List<AbilityTarget> legalTargets,
        boolean maySkip) {
    public GrimoireOpportunityRecord {
        projections = List.copyOf(projections);
        legalTargets = List.copyOf(legalTargets);
    }
}
