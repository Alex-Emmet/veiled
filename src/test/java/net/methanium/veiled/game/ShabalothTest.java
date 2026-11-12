package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.ResolutionContext;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.NightResolver;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.death.DeathRequest;
import net.methanium.veiled.game.death.DeathSource;
import net.methanium.veiled.game.role.RoleArchetype;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.role.Team;

class ShabalothTest {
    @BeforeEach
    void setup() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void killTargetsBothSelectedPlayers() {
        GameSession session = TestSessionFactory.create(3);
        var shabaloth = session.players().getFirst();
        shabaloth.setRole(new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 3)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var ability = new AbilityInstance(AbilityRegistry.get("shabaloth_kill"));
        shabaloth.abilities().add(ability);
        var targets = session.players().subList(1, 3).stream().map(player -> player.id()).toList();
        var intent = new AbilityIntent(shabaloth.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var effects = new ResolutionAccumulator();

        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null), intent, effects));
        assertEquals(2, effects.lethalAttempts().size());
    }

    @Test
    void revivalHappensBeforeFinalThreeVictoryCheck() {
        GameSession session = TestSessionFactory.create(6);
        var shabaloth = session.players().get(0);
        var oldVictim = session.players().get(1);
        var victimA = session.players().get(2);
        var victimB = session.players().get(3);
        shabaloth.setRole(new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 6)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var kill = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_kill"));
        var revival = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_revival"));
        shabaloth.abilities().add(kill);
        shabaloth.abilities().add(revival);
        session.deaths().resolve(List.of(new DeathRequest(oldVictim.id(), DeathCause.NIGHT_KILL,
            List.of(new DeathSource(shabaloth.id(), "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)), false)));
        assertFalse(oldVictim.alive());
        session.beginLaterNightForTesting(0);
        assertEquals(5, session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive).count());
        var intent = new AbilityIntent(shabaloth.id(), kill.instanceId(),
            new AbilityTarget.PlayerListTarget(List.of(victimA.id(), victimB.id())));
        var resolver = new NightResolver(session, new AbilityExecutor(session), new EffectResolver(session));
        session.actions().select(shabaloth.id(), kill.instanceId(), intent.target());
        session.actions().forceResolveNightDecisions();
        resolver.begin(session.actions().lockAllAndSnapshot());
        for (int tick = 0; tick < 32 && !resolver.complete(); tick++) resolver.tick(tick);
        assertTrue(resolver.complete());
        assertFalse(victimA.alive());
        assertFalse(victimB.alive());
        assertTrue(oldVictim.alive());
        assertEquals(4, session.players().stream().filter(net.methanium.veiled.game.player.GamePlayer::alive).count());
        assertNull(session.outcome());
    }

    @Test
    void deadShabalothDoesNotRunPostLethalRevival() {
        GameSession session = TestSessionFactory.create(6);
        var shabaloth = session.players().get(0);
        var oldVictim = session.players().get(1);
        shabaloth.setRole(new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 6)) {
            player.setRole(new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var revival = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_revival"));
        shabaloth.abilities().add(revival);
        session.deaths().resolve(List.of(new DeathRequest(oldVictim.id(), DeathCause.NIGHT_KILL,
            List.of(new DeathSource(shabaloth.id(), "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)), false)));
        session.advanceRound();
        session.deaths().resolve(shabaloth.id(), DeathCause.ABILITY);
        NightResolver resolver = new NightResolver(session, new AbilityExecutor(session), new EffectResolver(session));
        resolver.begin(Map.of());
        for (int tick = 0; tick < 32 && !resolver.complete(); tick++) resolver.tick(session.currentTick());
        assertTrue(resolver.complete());
        assertFalse(shabaloth.alive());
        assertFalse(oldVictim.alive());
    }
}
