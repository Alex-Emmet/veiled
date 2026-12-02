package net.methanium.veiled.game.role.information;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.session.error.GameRuleException;

class RavenkeeperTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void actsAfterConfirmedNightDeath() {
        var fixture = deadOwnerFixture();
        var session = fixture.session();
        var ravenkeeper = fixture.owner();
        var target = fixture.target();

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
        var fixture = hiddenDeathFixture();
        var session = fixture.session();
        var ravenkeeper = fixture.owner();
        var deadTarget = fixture.target();

        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            ravenkeeper.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        PendingAbilityPrompt prompt = session.prompts().pending().iterator().next();
        session.prompts().answer(ravenkeeper.id(), prompt.promptId(),
            new AbilityTarget.PlayerTarget(deadTarget.id()));
        assertFalse(ravenkeeper.knowledge().entries().isEmpty());
    }

    @Test
    void publiclyRevealedDeathCannotBeSelected() {
        var fixture = hiddenDeathFixture();
        var session = fixture.session();
        var ravenkeeper = fixture.owner();
        var deadTarget = fixture.target();
        session.presentation().revealLifeState(deadTarget.id());

        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            ravenkeeper.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        PendingAbilityPrompt prompt = session.prompts().pending().iterator().next();
        assertThrows(GameRuleException.class, () -> session.prompts().answer(
            ravenkeeper.id(), prompt.promptId(), new AbilityTarget.PlayerTarget(deadTarget.id())));
    }

    @Test
    void disconnectedOwnerRecoversAtTimeout() {
        var fixture = deadOwnerFixture();
        var session = fixture.session();
        var owner = fixture.owner();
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
        PlayerTestAccess.setRole(session.players().get(1), new RoleInstance(RoleRegistry.get("chef")));
        PlayerTestAccess.setRole(owner, new RoleInstance(RoleRegistry.get("ravenkeeper")));
        PlayerTestAccess.addAbility(owner, new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        owner.markDead();
        session.resolveEvent(new GameEvent.PlayerDied(new DeathRecord(
            owner.id(), DeathCause.NIGHT_KILL, 1, MatchPhase.NIGHT_RESOLUTION, List.of())));

        session.prompts().tick(session.prompts().pending().iterator().next().timeoutTick());

        assertTrue(session.prompts().hasPending());
    }

    private record Fixture(GameSession session, GamePlayer owner, GamePlayer target) {}

    private static Fixture deadOwnerFixture() {
        var session = TestSessionFactory.create(2);
        var owner = session.players().getFirst();
        var target = session.players().get(1);
        PlayerTestAccess.setRole(owner, new RoleInstance(RoleRegistry.get("ravenkeeper")));
        PlayerTestAccess.setRole(target, new RoleInstance(RoleRegistry.get("chef")));
        PlayerTestAccess.addAbility(owner, new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        owner.markDead();
        return new Fixture(session, owner, target);
    }

    private static Fixture hiddenDeathFixture() {
        var session = TestSessionFactory.create(3);
        var owner = session.players().getFirst();
        var target = session.players().get(1);
        PlayerTestAccess.setRole(owner, new RoleInstance(RoleRegistry.get("ravenkeeper")));
        PlayerTestAccess.setRole(target, new RoleInstance(RoleRegistry.get("monk")));
        PlayerTestAccess.setRole(session.players().get(2), new RoleInstance(RoleRegistry.get("chef")));
        PlayerTestAccess.addAbility(owner, new AbilityInstance(AbilityRegistry.get("ravenkeeper_info")));
        owner.markDead();
        target.markDead();
        return new Fixture(session, owner, target);
    }

}
