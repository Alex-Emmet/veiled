package net.methanium.veiled.game.death;

import java.util.List;
import net.methanium.veiled.game.action.MatchMemoryEffect;
import net.methanium.veiled.game.action.RoleMemoryEffect;
import net.methanium.veiled.game.action.RoleTransformEffect;

/** A null request cancels the original death. Additional requests are already-final deaths. */
public record LethalReplacement(DeathRequest request, List<RoleTransformEffect> transformations,
        List<RoleMemoryEffect> roleMemory, List<MatchMemoryEffect<?>> matchMemory,
        List<Object> causalFacts, List<DeathRequest> additionalDeaths) {
    public LethalReplacement {
        transformations = List.copyOf(transformations);
        roleMemory = List.copyOf(roleMemory);
        matchMemory = List.copyOf(matchMemory);
        causalFacts = List.copyOf(causalFacts);
        additionalDeaths = List.copyOf(additionalDeaths);
    }

    public static LethalReplacement unchanged(DeathRequest request) {
        return new LethalReplacement(request, List.of(), List.of(), List.of(), List.of(), List.of());
    }
}
