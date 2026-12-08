package net.methanium.veiled.game.mechanics.death.rules;

import net.methanium.veiled.game.mechanics.death.model.*;

import java.util.List;
import net.methanium.veiled.game.mechanics.action.effect.memory.MatchMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.memory.RoleMemoryEffect;
import net.methanium.veiled.game.mechanics.action.effect.role.RoleTransformEffect;

/** A null request cancels the original death. Additional requests are already-final deaths. */
public record LethalReplacement(DeathRequest request, List<RoleTransformEffect> transformations,
        List<RoleMemoryEffect> roleMemory, List<MatchMemoryEffect<?>> matchMemory,
        List<net.methanium.veiled.game.history.HistoryFact> causalFacts, List<DeathRequest> additionalDeaths,
        ReplacementDeathEvidence deathEvidence) {
    public LethalReplacement(DeathRequest request, List<RoleTransformEffect> transformations,
            List<RoleMemoryEffect> roleMemory, List<MatchMemoryEffect<?>> matchMemory,
            List<net.methanium.veiled.game.history.HistoryFact> causalFacts, List<DeathRequest> additionalDeaths) {
        this(request, transformations, roleMemory, matchMemory, causalFacts, additionalDeaths, null);
    }

    public LethalReplacement {
        transformations = List.copyOf(transformations);
        roleMemory = List.copyOf(roleMemory);
        matchMemory = List.copyOf(matchMemory);
        causalFacts = List.copyOf(causalFacts);
        additionalDeaths = List.copyOf(additionalDeaths);
        if (deathEvidence != null && !causalFacts.contains(deathEvidence.replacement()))
            throw new IllegalArgumentException("Death evidence requires the replacement fact");
    }

    public static LethalReplacement unchanged(DeathRequest request) {
        return new LethalReplacement(request, List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
