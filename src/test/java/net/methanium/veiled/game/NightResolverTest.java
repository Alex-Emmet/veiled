package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.config.WaitingConfig;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.NightResolver;
import net.methanium.veiled.game.action.NightResolutionState;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRoster;
import net.methanium.veiled.game.role.RosterCounts;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.win.StandardWinRules;
import net.methanium.veiled.map.MapDefinition;
import net.methanium.veiled.map.PositionRegion;

class NightResolverTest {
    @Test
    void lethalResolutionUsesImmediateDeathEffectsBarrier() {
        GameSession session = sessionWithoutWinCondition();
        NightResolver resolver = new NightResolver(
            session, new AbilityExecutor(session), new EffectResolver(session));

        resolver.begin(Map.of());
        resolver.tick(0);
        resolver.tick(0);
        resolver.tick(0);

        assertEquals(NightResolutionState.DEATH_EFFECTS, resolver.state());

        resolver.tick(0);

        assertNotEquals(NightResolutionState.DEATH_EFFECTS, resolver.state());
    }

    @Test
    void terminalCheckWaitsUntilMechanicalStepsFinish() {
        GameSession session = session();
        session.players().get(0).setRole(new RoleInstance(badRole()));
        session.players().get(1).setRole(new RoleInstance(goodRole()));
        session.players().get(2).setRole(new RoleInstance(goodRole()));

        NightResolver resolver = new NightResolver(
            session, new AbilityExecutor(session), new EffectResolver(session));
        resolver.begin(Map.of());
        boolean informationStarted = false;
        for (int tick = 0; tick < 20 && !resolver.complete(); tick++) {
            resolver.tick(tick);
            informationStarted |= resolver.state() == NightResolutionState.INFORMATION;
        }

        assertTrue(resolver.complete());
        assertFalse(informationStarted);
        assertEquals(NightResolutionState.COMPLETE, resolver.state());
        assertEquals(Team.BAD, session.outcome().winningTeam());
    }

    private static RoleDefinition goodRole() {
        return role("good", Team.GOOD, RoleArchetype.VILLAGER, StandardWinRules.GOOD_NO_INSTIGATOR);
    }

    private static RoleDefinition badRole() {
        return role("bad", Team.BAD, RoleArchetype.INSTIGATOR, StandardWinRules.BAD_FINAL_THREE);
    }

    private static RoleDefinition role(String id, Team team, RoleArchetype archetype,
            net.methanium.veiled.game.win.RoleWinRule win) {
        return new RoleDefinition(id, "", "", team, archetype, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(win), List.of());
    }

    private static GameSession session() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var preset = new ArchetypePreset("test", Map.of(3, new RosterCounts(2, 0, 0, 1)), Set.of());
<<<<<<< HEAD
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1);
=======
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(2, 0, 0, 1));
        var map = new MapDefinition(2, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), 0);
        return TestSessionFactory.create(new WaitingConfig(null, "test", config), preset, ids, map, roster);
    }

    private static GameSession sessionWithoutWinCondition() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var preset = new ArchetypePreset("test", Map.of(4, new RosterCounts(4, 0, 0, 0)), Set.of());
<<<<<<< HEAD
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1);
=======
        var config = new GameConfig(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
            1.0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1);
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(4, 0, 0, 0));
        var map = new MapDefinition(2, "test", "test", "minecraft:overworld", null, null,
            List.of(), List.of(new PositionRegion(0, 0, 0, 0, 0, 1)), 0);
        GameSession session = TestSessionFactory.create(new WaitingConfig(null, "test", config), preset, ids, map, roster);
        for (int index = 0; index < session.players().size(); index++) {
            var player = session.players().get(index);
            player.setRole(new RoleInstance(new RoleDefinition(
                "neutral_" + player.id(), "", "", index == 0 ? Team.BAD : Team.GOOD,
                index == 0 ? RoleArchetype.INSTIGATOR : RoleArchetype.VILLAGER, List.of(),
                RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
                List.of(), List.of())));
        }
        return session;
    }
}
