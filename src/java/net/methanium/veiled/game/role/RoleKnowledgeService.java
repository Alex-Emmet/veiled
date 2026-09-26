package net.methanium.veiled.game.role;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import net.methanium.veiled.game.GameRandom;
import net.methanium.veiled.game.GameSession;

public final class RoleKnowledgeService {
    private final GameSession session;

    public RoleKnowledgeService(GameSession session) {
        this.session = session;
    }

    public List<RoleDefinition> randomSafeClaimRoles(int amount, GameRandom random) {
        Set<String> unavailable = session.roster().selectedRoles().stream()
            .map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));

        List<RoleDefinition> candidates = session.possibleRoleIds().stream()
            .map(session.content()::role)
            .filter(role -> role.team() == Team.GOOD)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER
                || role.archetype() == RoleArchetype.BURDENER)
            .filter(role -> !role.id().equals("drunk"))
            .filter(role -> !unavailable.contains(role.id()))
            .toList();
        if (candidates.size() < amount) throw new IllegalStateException(
            "Preset cannot provide " + amount + " socially safe Instigator claims");
        return random.shuffled(candidates).subList(0, amount);
    }
}
