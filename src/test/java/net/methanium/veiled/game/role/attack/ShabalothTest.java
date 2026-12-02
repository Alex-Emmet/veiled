package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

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

import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionContext;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.DeathSource;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.ResolutionLimits;
import net.methanium.veiled.game.mechanics.resolution.RuleResolutionCoordinator;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.random.GameRandom;
import net.methanium.veiled.game.session.random.RandomDomain;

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
        PlayerTestAccess.setRole(shabaloth, new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 3)) {
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        var ability = new AbilityInstance(AbilityRegistry.get("shabaloth_kill"));
        PlayerTestAccess.addAbility(shabaloth, ability);
        var targets = session.players().subList(1, 3).stream().map(player -> player.id()).toList();
        var intent = new AbilityIntent(shabaloth.id(), ability.instanceId(), new AbilityTarget.PlayerListTarget(targets));
        var effects = new ResolutionAccumulator();

        assertTrue(ability.definition().effect().resolve(new ResolutionContext(session, ability, null, net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(shabaloth)), intent, effects));
        assertEquals(2, effects.lethalAttempts().size());
    }

    @Test
    void revivalHappensBeforeFinalThreeVictoryCheck() {
        GameSession session = revivalSession();
        var shabaloth = session.players().get(0);
        var oldVictim = session.players().get(1);
        var victimA = session.players().get(2);
        var victimB = session.players().get(3);
        var kill = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_kill"));
        var revival = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_revival"));
        PlayerTestAccess.addAbility(shabaloth, kill);
        PlayerTestAccess.addAbility(shabaloth, revival);
        recordShabalothKill(session, shabaloth.id(), oldVictim.id());
        assertFalse(oldVictim.alive());
        SessionTestAccess.beginLaterNight(session, 0);
        assertEquals(5, session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive).count());
        var intent = new AbilityIntent(shabaloth.id(), kill.instanceId(),
            new AbilityTarget.PlayerListTarget(List.of(victimA.id(), victimB.id())));
        var resolver = new NightResolver(session, new AbilityExecutor(session), new EffectResolver(session));
        session.actions().select(shabaloth.id(), kill.instanceId(), intent.target());
        session.actions().forceResolveNightDecisions();
        resolver.begin(NightAdmissionTestAccess.lockAllAndSnapshot(session));
        for (int tick = 0; tick < 32 && !resolver.complete(); tick++) resolver.tick(tick);
        assertTrue(resolver.complete());
        assertFalse(victimA.alive());
        assertFalse(victimB.alive());
        assertTrue(oldVictim.alive());
        assertEquals(4, session.players().stream().filter(net.methanium.veiled.game.participant.player.GamePlayer::alive).count());
        assertNull(session.outcome());
    }

    @Test
    void deadShabalothDoesNotRunPostLethalRevival() {
        GameSession session = revivalSession();
        var shabaloth = session.players().get(0);
        var oldVictim = session.players().get(1);
        var revival = session.newAbilityInstance(shabaloth, AbilityRegistry.get("shabaloth_revival"));
        PlayerTestAccess.addAbility(shabaloth, revival);
        recordShabalothKill(session, shabaloth.id(), oldVictim.id());
        SessionTestAccess.advanceRound(session);
        session.deaths().resolve(shabaloth.id(), DeathCause.ABILITY);
        NightResolver resolver = new NightResolver(session, new AbilityExecutor(session), new EffectResolver(session));
        resolver.begin(Map.of());
        for (int tick = 0; tick < 32 && !resolver.complete(); tick++) resolver.tick(session.currentTick());
        assertTrue(resolver.complete());
        assertFalse(shabaloth.alive());
        assertFalse(oldVictim.alive());
    }

    @Test
    void slicedRevivalUsesDeathOrderAndCancellationKeepsTheDrawsAvailable() {
        for (boolean cancel : List.of(false, true)) {
            var session = revivalSession();
            var owner = session.players().getFirst();
            var first = session.players().get(3);
            var second = session.players().get(1);
            var superseded = session.players().get(4);
            var current = session.players().get(5);
            var revival = session.newAbilityInstance(owner, AbilityRegistry.get("shabaloth_revival"));
            PlayerTestAccess.addAbility(owner, revival);
            var source = new DeathSource(owner.id(), "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR);
            for (int index = 0; index < 40; index++) {
                session.ledger().death(new DeathRecord(session.players().get(2).id(), DeathCause.NIGHT_KILL,
                    0, MatchPhase.NIGHT_RESOLUTION, List.of(source)));
            }
            for (var victim : List.of(first, second, superseded, current)) {
                victim.markDead();
                session.ledger().death(new DeathRecord(victim.id(), DeathCause.NIGHT_KILL,
                    victim == current ? 1 : 0, MatchPhase.NIGHT_RESOLUTION, List.of(source)));
            }
            session.ledger().death(new DeathRecord(superseded.id(), DeathCause.ABILITY,
                0, MatchPhase.NIGHT_RESOLUTION, List.of()));
            SessionTestAccess.advanceRound(session);

            var expectedRandom = new GameRandom(RandomDomain.SETUP_INFORMATION.seed(session.seed()));
            var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(100, 1_000, 100, 1, 1_000));
            coordinator.enqueueAutomaticEvaluation(List.of(new GameEvent.NightStep(session.round(), ResolutionStep.POST_LETHAL)),
                ability -> ability == revival);
            for (int tick = 0; tick < 20; tick++) coordinator.pumpForTick(tick);
            assertTrue(coordinator.evaluating());
            assertRevivalUncommitted(revival, first, second);

            if (cancel) {
                coordinator.cancelPendingResolutions();
                coordinator.pumpForTick(20);
                assertRevivalUncommitted(revival, first, second);
            } else {
                assertTrue(expectedRandom.chance(0.5));
                var expected = expectedRandom.choose(List.of(first, second));
                for (int tick = 20; tick < 1_000 && !coordinator.stable(); tick++) coordinator.pumpForTick(tick);
                assertTrue(coordinator.stable(), coordinator.failure());
                assertEquals(expected == first, first.alive());
                assertEquals(expected == second, second.alive());
                assertFalse(revival.hasUses());
            }
            assertFalse(superseded.alive());
            assertFalse(current.alive());
            assertEquals(expectedRandom.nextLong(), session.random().nextLong());
        }
    }

    private static void assertRevivalUncommitted(AbilityInstance revival, GamePlayer first, GamePlayer second) {
        assertFalse(first.alive());
        assertFalse(second.alive());
        assertTrue(revival.hasUses());
    }

    private static GameSession revivalSession() {
        GameSession session = TestSessionFactory.create(6);
        PlayerTestAccess.setRole(session.players().getFirst(), new RoleInstance(RoleRegistry.get("shabaloth")));
        for (var player : session.players().subList(1, 6)) {
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get("washerwoman")));
        }
        return session;
    }

    private static void recordShabalothKill(GameSession session, java.util.UUID shabaloth, java.util.UUID victim) {
        session.deaths().resolve(List.of(new DeathRequest(victim, DeathCause.NIGHT_KILL,
            List.of(new DeathSource(shabaloth, "shabaloth_kill", AttackKind.DEMON_NIGHT_KILL,
                Team.BAD, RoleArchetype.INSTIGATOR)), false)));
    }
}
