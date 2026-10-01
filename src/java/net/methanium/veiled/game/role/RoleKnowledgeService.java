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
        return randomAbsentRoles(amount, role -> role.team() == Team.GOOD
            && role.archetype() == RoleArchetype.VILLAGER && !role.id().equals("drunk"), random);
    }

    public List<RoleDefinition> randomAbsentRoles(int amount,
            java.util.function.Predicate<RoleDefinition> eligible, GameRandom random) {
        Set<String> unavailable = session.roster().selectedRoles().stream()
            .map(RoleDefinition::id)
            .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));
        session.players().stream()
            .filter(player -> player.role() != null && player.role().definition().id().equals("drunk"))
            .map(player -> player.role().apparentDefinition().id())
            .forEach(unavailable::add);

        List<RoleDefinition> candidates = session.possibleRoleIds().stream()
            .map(session.content()::role)
            .filter(eligible)
            .filter(role -> !unavailable.contains(role.id()))
            .toList();
        if (candidates.size() < amount) throw new IllegalStateException(
            "Roster configuration cannot provide " + amount + " absent roles for knowledge grant");
        return random.shuffled(candidates).subList(0, amount);
    }
}
