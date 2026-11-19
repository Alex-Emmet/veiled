package net.methanium.veiled.game.content.role.transition;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.state.GameSession;

public final class RoleKnowledgeService {
    private final GameSession session;

    public RoleKnowledgeService(GameSession session) {
        this.session = session;
    }

    public List<RoleDefinition> randomSafeClaimRoles(int amount, GameRandom random) {
        return randomAbsentRoles(amount, role -> role.team() == Team.GOOD
            && role.archetype() == RoleArchetype.VILLAGER && !role.id().equals("drunk"), random);
    }

    public List<RoleDefinition> randomAbsentRoles(int amount,
            java.util.function.Predicate<RoleDefinition> eligible, GameRandom random) {
        Set<String> unavailable = session.roster().selectedRoles().stream()
            .map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        for (var player : session.players()) {
            if (player.role() != null) unavailable.add(player.role().apparentDefinition().id());
        }

        List<RoleDefinition> candidates = session.possibleRoleIds().stream()
            .map(session.content()::role)
            .filter(eligible)
            .filter(role -> !unavailable.contains(role.id()))
            .toList();
        if (candidates.size() < amount) throw new IllegalStateException(
            "Roster configuration cannot provide " + amount + " socially safe absent roles");
        return random.shuffled(candidates).subList(0, amount);
    }
}
