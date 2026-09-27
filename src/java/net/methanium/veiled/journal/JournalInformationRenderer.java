package net.methanium.veiled.journal;

import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.Observation;

public final class JournalInformationRenderer {
    private final JournalFormatter format;

    public JournalInformationRenderer(JournalFormatter format) {
        this.format = format;
    }

    public String render(Observation observation, InformationValue value) {
        if (observation.sourceAbilityId() == null) return format.informationValue(value);
        return switch (observation.sourceAbilityId()) {
            case "oracle_info" -> count(value, "dead player", "dead players");
            case "empath_info" -> count(value, "living neighbour", "living neighbours");
            case "chef_info" -> count(value, "adjacent Bad pair", "exists");
            case "clockmaker_info" -> clockmaker(value);
            case "town_crier_info" -> bool(value, "an Accomplice nominated today", "no Accomplice nominated today");
            case "flowergirl_info" -> bool(value, "an Instigator cast a YES vote today", "no Instigator cast a YES vote today");
            case "coroner_info" -> bool(value,
                "at least one player who died tonight was killed by a Good ability",
                "no player who died tonight was killed by a Good ability");
            case "washerwoman_info", "librarian_info", "investigator_info" -> candidate(observation, value);
            default -> format.informationValue(value);
        };
    }

    private static String count(InformationValue value, String singular, String plural) {
        int count = value.integerValue();
        return count + " " + (count == 1 ? singular : plural) + (count == 1 ? " registers" : " register") + " as Evil";
    }

    private static String clockmaker(InformationValue value) {
        int distance = value.integerValue();
        if (distance == 0) return "no registered Instigator-Accomplice pair existed for this reading";
        return "the nearest registered Instigator and Accomplice are " + distance + (distance == 1 ? " seat apart" : " seats apart");
    }

    private static String bool(InformationValue value, String yes, String no) {
        return Boolean.TRUE.equals(value.booleanValue()) ? yes : no;
    }

    private String candidate(Observation observation, InformationValue value) {
        String archetype = switch (observation.sourceAbilityId()) {
            case "washerwoman_info" -> "Villager";
            case "librarian_info" -> "Burdener";
            default -> "Accomplice";
        };
        var candidate = value.candidateRole();
        if (candidate.noneInPlay()) return "nobody registered as an " + archetype + " for this reading";
        return "one of " + format.players(candidate.players()) + " is the " + format.role(candidate.roleId());
    }
}
