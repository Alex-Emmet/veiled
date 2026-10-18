package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.GameResultView;

final class LetterModelFactory {
    private LetterModelFactory() {}

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game) {
        return build(reference, game, game == null ? null : game.result());
    }

    static List<LetterModel> build(BookReferenceView reference, PlayerGameView game, GameResultView matchResult) {
        List<LetterModel> result = new ArrayList<>();
        if (game != null) result.add(roleLetter(reference, game));
        result.add(rosterLetter(reference, game));
        if (game != null) {
            var gained = game.knowledge().stream().filter(entry -> entry.phase() != MatchPhase.STARTING).toList();
            if (!gained.isEmpty()) {
                var paragraphs = KnowledgeSentenceFormatter.format(reference, game, gained);
                result.add(new LetterModel(game.matchId() + ":information", LetterKind.ROLE_INFORMATION, paragraphs));
            }
            if (game.ownRole().id().equals("hitman") && !game.privateHitmanTargetRoleIds().isEmpty()) {
                result.add(hitmanLetter(reference, game));
            }
            if (game.ownRole().id().equals("hydra")) {
                result.add(new LetterModel(game.matchId() + ":hydra", LetterKind.HYDRA,
                    List.of(LetterTextTemplate.translated("ability.veiled.hydra_consensus.description", Map.of()))));
            }
        }
        if (matchResult != null) result.add(summaryLetter(matchResult));
        return List.copyOf(result);
    }

    private static LetterModel roleLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.you_are", Map.of("role", LetterText.role(reference, game.ownRole().id()))));
        for (String key : game.ownWinConditions()) {
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.win_condition", Map.of("condition", LetterText.translated(key))));
        }
        paragraphs.addAll(KnowledgeSentenceFormatter.format(reference, game,
            game.knowledge().stream().filter(entry -> entry.phase() == MatchPhase.STARTING).toList()));
        if (game.ownRole().id().equals("hunter") && game.privateHunterTrophies() >= 0) {
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.role.hunter_trophies",
                Map.of("count", LetterText.number(game.privateHunterTrophies()))));
        }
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

    private static LetterModel hitmanLetter(BookReferenceView reference, PlayerGameView game) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.role.hitman_contract",
            game.privateHitmanTargetRoleIds().stream().map(id -> LetterText.role(reference, id)).toList(), "letter.veiled.list.join"));
        if (!game.privateHitmanCompletedRoleIds().isEmpty()) {
            paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.role.hitman_completed",
                game.privateHitmanCompletedRoleIds().stream().map(id -> LetterText.role(reference, id)).toList(), "letter.veiled.list.join"));
        }
        return new LetterModel(game.matchId() + ":hitman_contract", LetterKind.HITMAN_CONTRACT, paragraphs);
    }

    private static LetterModel summaryLetter(GameResultView result) {
        List<LetterParagraph> paragraphs = new ArrayList<>();
        paragraphs.add(LetterTextTemplate.translated("letter.veiled.summary.winner", Map.of(
            "team", LetterSpan.text(net.methanium.veiled.client.ClientText.team(result.winningTeam())))));
        paragraphs.add(new LetterParagraph(List.of(LetterText.translated(result.descriptionTranslationKey()))));
        for (var player : result.players()) {
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.summary.player", Map.of(
                "player", LetterText.raw(player.name()), "role", LetterSpan.text(GameResultText.roleAndStatus(player)))));
        }
        return new LetterModel("match_summary", LetterKind.SUMMARY, paragraphs);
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
        for (var rule : reference.publicRoleRules()) {
            String owner = rule.ownerRoleId();
            if (owner.isEmpty()) {
                paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster." + rule.ruleId(), Map.of()));
                continue;
            }
            if (!available.contains(owner)) continue;
            Map<String, LetterSpan> arguments = new LinkedHashMap<>();
            arguments.put(owner, LetterText.role(reference, owner));
            for (var argument : rule.arguments()) {
                arguments.put(argument.name(), switch (argument.kind()) {
                    case NUMBER -> LetterText.number(Integer.parseInt(argument.value()));
                    case ROLE -> LetterText.role(reference, argument.value());
                    case TRANSLATION -> LetterText.translated(argument.value());
                });
            }
            boolean roleGuaranteed = reference.guaranteedRoleIds().contains(owner);
            paragraphs.add(LetterTextTemplate.translated("letter.veiled.roster.rule." + rule.ruleId() + "."
                + (roleGuaranteed ? "guaranteed" : "possible"), arguments));
        }
        if (game != null) {
            var rules = game.publicParameters();
            if (available.contains("hitman") && !rules.publicHitmanTargetRoleIds().isEmpty()) {
                paragraphs.add(LetterTextTemplate.translatedList("letter.veiled.roster.hitman_targets",
                    rules.publicHitmanTargetRoleIds().stream().map(id -> LetterText.role(reference, id)).toList(),
                    "letter.veiled.list.join"));
            }
        }
        return new LetterModel("roster", LetterKind.ROSTER, paragraphs);
    }

}
