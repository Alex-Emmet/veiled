package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.RoleSetupHooks;
import net.methanium.veiled.game.role.RosterModifiers;
import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.server.GameRuleException;

class RavenkeeperTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void actsAfterConfirmedNightDeath() {
        GameSession session = TestSessionFactory.create(2);
        GamePlayer ravenkeeper = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        ravenkeeper.setRole(new RoleInstance(RoleRegistry.get("ravenkeeper")));
        target.setRole(new RoleInstance(role("target")));
        ravenkeeper.abilities().add(new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        ravenkeeper.markDead();

        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            ravenkeeper.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        assertFalse(ravenkeeper.alive());
        assertTrue(session.prompts().hasPending());
        assertFalse(session.resolution().stable());
        PendingAbilityPrompt prompt = session.prompts().pending().iterator().next();

        session.prompts().answer(ravenkeeper.id(), prompt.promptId(),
            new AbilityTarget.PlayerTarget(target.id()));

        assertFalse(session.prompts().hasPending());
        assertTrue(session.resolution().stable());
        assertFalse(ravenkeeper.knowledge().entries().isEmpty());
    }

    @Test
    void hiddenNightDeathRemainsSelectable() {
        GameSession session = TestSessionFactory.create(3);
        GamePlayer ravenkeeper = session.players().getFirst();
        GamePlayer deadTarget = session.players().get(1);
        ravenkeeper.setRole(new RoleInstance(RoleRegistry.get("ravenkeeper")));
        deadTarget.setRole(new RoleInstance(role("dead_target")));
        session.players().get(2).setRole(new RoleInstance(role("living_target")));
        ravenkeeper.abilities().add(new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        ravenkeeper.markDead();
        deadTarget.markDead();

        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            ravenkeeper.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        PendingAbilityPrompt prompt = session.prompts().pending().iterator().next();
        session.prompts().answer(ravenkeeper.id(), prompt.promptId(),
            new AbilityTarget.PlayerTarget(deadTarget.id()));
        assertFalse(ravenkeeper.knowledge().entries().isEmpty());
    }

    @Test
    void publiclyRevealedDeathCannotBeSelected() {
        GameSession session = TestSessionFactory.create(3);
        GamePlayer ravenkeeper = session.players().getFirst();
        GamePlayer deadTarget = session.players().get(1);
        ravenkeeper.setRole(new RoleInstance(RoleRegistry.get("ravenkeeper")));
        deadTarget.setRole(new RoleInstance(role("dead_target")));
        session.players().get(2).setRole(new RoleInstance(role("living_target")));
        ravenkeeper.abilities().add(new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        ravenkeeper.markDead();
        deadTarget.markDead();
        session.presentation().revealLifeState(deadTarget.id());

        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            ravenkeeper.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        PendingAbilityPrompt prompt = session.prompts().pending().iterator().next();
        assertThrows(GameRuleException.class, () -> session.prompts().answer(
            ravenkeeper.id(), prompt.promptId(), new AbilityTarget.PlayerTarget(deadTarget.id())));
    }

    @Test
    void disconnectedOwnerGetsValidTargetAtTimeout() {
        GameSession session = TestSessionFactory.create(2);
        GamePlayer owner = session.players().getFirst();
        GamePlayer target = session.players().get(1);
        owner.setRole(new RoleInstance(RoleRegistry.get("ravenkeeper")));
        target.setRole(new RoleInstance(role("target")));
        owner.abilities().add(new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        owner.markDead();
        owner.setConnected(false);
        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            owner.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        long deadline = session.prompts().pending().iterator().next().timeoutTick();
        session.prompts().tick(deadline);

        assertFalse(session.prompts().hasPending());
        assertFalse(owner.knowledge().entries().isEmpty());
    }

    @Test
    void connectedOwnerKeepsRequiredPromptAfterTimeout() {
        GameSession session = TestSessionFactory.create(2);
        GamePlayer owner = session.players().getFirst();
        session.players().get(1).setRole(new RoleInstance(role("target")));
        owner.setRole(new RoleInstance(RoleRegistry.get("ravenkeeper")));
        owner.abilities().add(new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        owner.markDead();
        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            owner.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        session.prompts().tick(session.prompts().pending().iterator().next().timeoutTick());

        assertTrue(session.prompts().hasPending());
    }

    private static RoleDefinition role(String id) {
        return new RoleDefinition(id, "", "", Team.GOOD, RoleArchetype.VILLAGER, List.of(),
            RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
            List.of(), List.of());
    }
}
