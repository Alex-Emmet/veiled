package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import java.util.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;

final class LetterSemanticProjector {
    private record Role(RolePublicView display, List<String> wins, int trophies) {}
    private record Team(List<BadTeamMemberView> members, List<KnowledgeView> identities) {}
    private record Contract(boolean privateContract, List<String> targets, List<String> completed, List<PublicRoleRuleView> rules) {}

    private LetterSemanticProjector() {}

    static Map<String, LetterInboxLedger.Input<Object>> capture(PlayerGameView game) {
        var result = new LinkedHashMap<String, LetterInboxLedger.Input<Object>>();
        String prefix = game.matchId() + ":";
        put(result, prefix + "role", new Role(game.ownRole(), List.copyOf(game.ownWinConditions()),
            game.ownRole().id().equals("hunter") ? game.roleState().hunterTrophies() : -1));
        var groups = LetterKnowledgeRouting.partition(game.knowledge());
        var suffixes = Map.of(LetterKnowledgeRouting.Group.INITIAL, "initial_information",
            LetterKnowledgeRouting.Group.DAILY, "information", LetterKnowledgeRouting.Group.TEAM, "team_information",
            LetterKnowledgeRouting.Group.SAFE_CLAIMS, "safe_claims", LetterKnowledgeRouting.Group.PROSECUTOR, "prosecutor_contract",
            LetterKnowledgeRouting.Group.HYDRA_REVEAL, "hydra_reveal");
        suffixes.forEach((group, suffix) -> LetterModelFactory.readingsBySource(groups.get(group)).forEach((source, readings) ->
            put(result, LetterModelFactory.knowledgeId(game, suffix, source), readings)));
        var members = game.badTeamMembers().stream().filter(member -> !member.playerId().equals(game.selfId())).toList();
        var identities = groups.get(LetterKnowledgeRouting.Group.LUNATIC_IDENTITIES);
        if (!members.isEmpty() || !identities.isEmpty()) put(result, prefix + "team", new Team(members, List.copyOf(identities)));
        var declarations = new LinkedHashMap<String, List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration>>();
        for (var declaration : game.publicDeclarations()) declarations.computeIfAbsent(declaration.titleTranslationKey(), ignored -> new ArrayList<>()).add(declaration);
        declarations.forEach((title, entries) -> {
            if (title.equals("splash.veiled.hydra_revealed.title")) {
                if (groups.get(LetterKnowledgeRouting.Group.HYDRA_REVEAL).isEmpty()) put(result, prefix + "hydra_reveal", List.copyOf(entries));
            } else put(result, prefix + "public_announcements:" + title, List.copyOf(entries));
        });
        if (game.ownRole().id().equals("hydra")) put(result, prefix + "hydra", "ability.veiled.hydra_consensus.description");
        boolean privateContract = game.publicParameters().publicHitmanTargetRoleIds().isEmpty();
        var targets = privateContract ? game.roleState().hitmanTargets() : game.publicParameters().publicHitmanTargetRoleIds();
        boolean hitman = game.ownRole().id().equals("hitman");
        if (!targets.isEmpty() && (!privateContract || hitman)) put(result, prefix + "hitman_contract",
            new Contract(privateContract, List.copyOf(targets), hitman ? List.copyOf(game.roleState().hitmanCompleted()) : List.of(),
                hitman ? game.publicParameters().roleRules().stream().filter(rule -> rule.ruleId().equals("hitman_progress")).toList() : List.of()));
        return Collections.unmodifiableMap(result);
    }
    private static void put(Map<String, LetterInboxLedger.Input<Object>> result, String id, Object value) {
        result.put(id, new LetterInboxLedger.Input<>(value, true, true));
    }
}
