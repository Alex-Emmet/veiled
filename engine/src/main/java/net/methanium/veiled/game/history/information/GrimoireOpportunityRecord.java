package net.methanium.veiled.game.history.information;

import net.methanium.veiled.game.knowledge.information.grimoire.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.knowledge.information.grimoire.GrimoireMark;

public record GrimoireOpportunityRecord(int round, long tick, UUID actor, UUID abilityInstanceId,
        String abilityId, List<GrimoireMark> projections, List<AbilityTarget> legalTargets,
        boolean maySkip) implements net.methanium.veiled.game.history.HistoryFact {
    public GrimoireOpportunityRecord {
        projections = List.copyOf(projections);
        legalTargets = List.copyOf(legalTargets);
    }
}
