package net.methanium.veiled.journal;

import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.game.information.InformationUnreliabilityCause;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.text.GameTerm;

public final class NarrativeUnreliabilityRenderer {
    public String describe(Observation observation) {
        var causes = observation.provenance().unreliabilityCauses();
        if (causes.isEmpty()) return null;
        return String.join("; ", causes.stream().sorted().map(cause -> switch (cause) {
            case DUD_ABILITY -> "the information came from a Dud Ability";
            case DEVOURED -> "the source player was Devoured";
            case POISONED -> "the source player was Poisoned";
            case FORCED -> EnglishCatalog.abilityName(observation.sourceAbilityId())
                + " was recorded as producing unreliable information";
        }).toList());
    }

    public Set<GameTerm> terminology(Set<InformationUnreliabilityCause> causes) {
        var result = new LinkedHashSet<GameTerm>();
        if (!causes.isEmpty()) result.add(GameTerm.UNRELIABLE_INFORMATION);
        if (causes.contains(InformationUnreliabilityCause.DUD_ABILITY)) result.add(GameTerm.DUD_ABILITY);
        if (causes.contains(InformationUnreliabilityCause.POISONED)) result.add(GameTerm.POISONED);
        return Set.copyOf(result);
    }
}
