package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;

public final class JournalInformationRenderer {
    private final JournalFormatter format;
    private final JournalKnowledgePresentations presentations;

    public JournalInformationRenderer(JournalFormatter format) {
        this.format = format;
        presentations = new JournalKnowledgePresentations(format);
    }

    public String render(Observation observation, InformationValue value) {
        return render(observation.sourceAbilityId(), observation.subject(), value);
    }

    public String render(String sourceAbilityId, InformationSubject subject, InformationValue value) {
        if (sourceAbilityId == null) return generic(value);
        String sentence = presentations.render(sourceAbilityId, subject, value);
        return sentence == null ? render(sourceAbilityId, value) : sentence;
    }

    public String render(String sourceAbilityId, InformationValue value) {
        if (sourceAbilityId == null) return generic(value);
        String sentence = presentations.render(sourceAbilityId, InformationSubject.none(), value);
        if (sentence != null) return sentence;
        return switch (sourceAbilityId) {
            case "oracle_info" -> evilCount(value, "dead player", "dead players");
            case "empath_info" -> evilCount(value, "living neighbor", "living neighbors");
            case "chef_info" -> chef(value);
            case "clockmaker_info" -> clockmaker(value);
            case "town_crier_info" -> bool(value, "a player who counts as an Accomplice made a valid nomination today",
                "no player who counts as an Accomplice made a valid nomination today");
            case "flowergirl_info" -> bool(value, "a player who counts as an Instigator cast a YES vote today",
                "no player who counts as an Instigator cast a YES vote today");
            case "coroner_info" -> bool(value,
                "at least one player who died tonight was killed by a Good ability",
                "no player who died tonight was killed by a Good ability");
            case "bellkeeper_info" -> bool(value,
                "at least one living neighbour was directly selected by a Bad player's active night ability",
                "neither living neighbour was directly selected by a Bad player's active night ability");
            case "washerwoman_info", "librarian_info", "investigator_info" -> candidate(value);
            default -> generic(value);
        };
    }

    private static String evilCount(InformationValue value, String singular, String plural) {
        int count = value.integerValue();
        return count + " " + (count == 1 ? singular + " counts" : plural + " count") + " as Evil";
    }

    private static String chef(InformationValue value) {
        int count = value.integerValue();
        return count + " neighboring " + (count == 1 ? "pair" : "pairs")
            + " in which both players count as Evil";
    }

    private static String clockmaker(InformationValue value) {
        int distance = value.integerValue();
        if (distance == 0) return "no pair of players counts as an Instigator and an Accomplice for this reading";
        return "the nearest players who count as an Instigator and an Accomplice are " + distance + (distance == 1 ? " seat apart" : " seats apart");
    }

    private static String bool(InformationValue value, String yes, String no) {
        return Boolean.TRUE.equals(value.booleanValue()) ? yes : no;
    }

    private String candidate(InformationValue value) {
        var candidate = value.candidateRole();
        if (candidate.noMatchingRegistration()) return "no player counts as a matching role for this reading";
        var players = candidate.players();
        String subjects = players.size() == 2
            ? "either " + format.player(players.get(0)) + " or " + format.player(players.get(1))
            : "one of " + format.players(players);
        return subjects + " counts as the " + format.role(candidate.roleId());
    }

    private String generic(InformationValue value) {
        return switch (value.type()) {
            case CANDIDATE_ROLE -> candidate(value);
            case PLAYER_ROLE_PAIRS -> JournalFormatter.join(value.playerRoles().stream()
                .map(pair -> format.player(pair.player()) + " counts as the " + format.role(pair.roleId())).toList());
            case TEAM -> switch (value.roleId()) {
                case "GOOD" -> "Good";
                case "BAD" -> "Evil";
                case "NEUTRAL" -> "Neutral";
                default -> throw new IllegalArgumentException("Unknown information team");
            };
            case ARCHETYPE -> format.archetype(net.methanium.veiled.game.content.role.definition.RoleArchetype.valueOf(value.roleId()));
            case TEXT -> net.methanium.veiled.presentation.text.VeiledMarkup.parse(value.textValue()).plainText();
            default -> format.informationValue(value);
        };
    }
}
