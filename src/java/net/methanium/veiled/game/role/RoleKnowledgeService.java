package net.methanium.veiled.game.role;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.GameSession;

public final class RoleKnowledgeService {
    private final GameSession session;

    public RoleKnowledgeService(GameSession session) {
        this.session = session;
    }

    public List<RoleDefinition> randomAbsentGoodVillagerRoles(int amount, Random random) {
        ArchetypePreset preset = session.publicPreset();
        List<RoleDefinition> candidates = RoleRegistry.all().stream()
            .filter(role -> role.team() == Team.GOOD)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> preset.possibleRoleIds().contains(role.id()))
            .filter(role -> !session.roster().containsRole(role.id()))
            .collect(ArrayList::new, ArrayList::add, ArrayList::addAll);
        if (candidates.size() < amount) throw new IllegalStateException(
            "Preset cannot provide " + amount + " Instigator safe claims");
        Collections.shuffle(candidates, random);
        return candidates.subList(0, amount);
    }

    public List<RoleDefinition> randomAbsentGoodVillagerRoles(int amount, net.methanium.veiled.game.GameRandom random) {
        ArchetypePreset preset = session.publicPreset();
        List<RoleDefinition> candidates = RoleRegistry.all().stream()
            .filter(role -> role.team() == Team.GOOD)
            .filter(role -> role.archetype() == RoleArchetype.VILLAGER)
            .filter(role -> preset.possibleRoleIds().contains(role.id()))
            .filter(role -> !session.roster().containsRole(role.id()))
            .toList();
        if (candidates.size() < amount) throw new IllegalStateException(
            "Preset cannot provide " + amount + " Instigator safe claims");
        return random.shuffled(candidates).subList(0, amount);
    }
}
