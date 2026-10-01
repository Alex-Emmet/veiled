package net.methanium.veiled.journal;

import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.game.information.InformationUnreliabilityCause;
import net.methanium.veiled.text.GameTerm;

public final class NarrativeUnreliabilityRenderer {
    public String describe(Set<InformationUnreliabilityCause> causes) {
        if (causes.isEmpty()) return null;
        return String.join("; ", causes.stream().sorted().map(cause -> switch (cause) {
            case DUD_ABILITY -> "the information came from a Dud Ability";
            case POISONED -> "the source player was Poisoned";
            case FORCED -> "another game effect allowed the information to be unreliable";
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
