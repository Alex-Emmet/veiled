package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.PlayerGameView;

final class LetterModelFactory {
    static final int MAX_LETTERS = 4;
    private LetterModelFactory() {}

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game) {
        List<LetterModel> result = new ArrayList<>();
        if (game != null) result.add(roleLetter(reference, game));
        result.add(rosterLetter(reference, game));
        if (game != null) {
            var gained = game.knowledge().stream().filter(entry -> entry.phase() != MatchPhase.STARTING).toList();
            if (!gained.isEmpty()) {
                var paragraphs = KnowledgeSentenceFormatter.format(reference, game, gained);
                result.add(new LetterModel(game.matchId() + ":information", LetterKind.ROLE_INFORMATION, paragraphs));
            }
        }
        if (result.size() > MAX_LETTERS) throw new IllegalStateException("Book screen supports at most four letters");
        return List.copyOf(result);
    }

    private static LetterModel roleLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.you_are", Map.of("role", LetterText.role(reference, game.ownRole().id()))));
        paragraphs.addAll(KnowledgeSentenceFormatter.format(reference, game,
            game.knowledge().stream().filter(entry -> entry.phase() == MatchPhase.STARTING).toList()));
        var teammates = game.badTeamMembers().stream().filter(member -> !member.playerId().equals(game.selfId())).toList();
        for (var archetype : teammates.stream().map(member -> member.archetype()).distinct().toList()) {
            String key = switch (archetype) {
                case INSTIGATOR -> "letter.veiled.role.bad_team.instigator";
                case ACCOMPLICE -> "letter.veiled.role.bad_team.accomplice";
                case VILLAGER, BURDENER -> throw new IllegalStateException(
                    "Bad-team member projected with non-Evil archetype " + archetype);
            };
            var players = teammates.stream().filter(member -> member.archetype() == archetype)
                .map(member -> LetterText.player(game, member.playerId())).toList();
            paragraphs.add(players.size() == 1 ? LetterTextTemplate.translated(key, Map.of("player", players.getFirst()))
                : LetterTextTemplate.translatedList(key + ".plural", players, "letter.veiled.list.join"));
        }
        return new LetterModel(game.matchId() + ":role", LetterKind.ROLE, paragraphs);
    }

    private static LetterModel rosterLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        var counts = reference.baseRoster();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.summary", Map.of(
            "villagers", LetterText.rosterCount("villager", counts.villagers()), "burdeners", LetterText.rosterCount("burdener", counts.burdeners()),
            "accomplices", LetterText.rosterCount("accomplice", counts.accomplices()), "instigators", LetterText.rosterCount("instigator", counts.instigators()))));
        Set<String> available = Set.copyOf(reference.availableRoleIds());
        Set<String> guaranteed = Set.copyOf(reference.guaranteedRoleIds());
        for (String archetype : List.of("villager", "burdener", "accomplice", "instigator")) {
            var archetypeRoles = reference.roles().stream().filter(role -> available.contains(role.id())
                && role.archetype().equalsIgnoreCase(archetype)).toList();
            for (var role : archetypeRoles) {
                if (guaranteed.contains(role.id())) {
                    paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.guaranteed." + archetype,
                        Map.of("role", LetterText.role(reference, role.id()))));
                }
            }
            var roles = archetypeRoles.stream().filter(role -> !guaranteed.contains(role.id())).toList();
            if (roles.isEmpty()) continue;
            paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.roster.available." + archetype,
                roles.stream().map(role -> LetterText.role(reference, role.id())).toList(), "letter.veiled.list.join"));
        }
        if (available.contains("general") && game != null) {
            boolean isGuaranteed = guaranteed.contains("general");
            paragraphs.add(LetterTextTemplate.translated(
                "letter.veiled.roster.general_deadline." + (isGuaranteed ? "guaranteed" : "possible"),
                Map.of("general", LetterText.role(reference, "general"), "day",
                    LetterText.number(game.publicParameters().generalDeadlineDay()))));
        }
        return new LetterModel("roster", LetterKind.ROSTER, paragraphs);
    }
}
