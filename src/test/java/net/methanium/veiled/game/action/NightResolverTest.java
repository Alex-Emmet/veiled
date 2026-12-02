package net.methanium.veiled.game.action;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.mechanics.death.life.*;
import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.action.night.NightResolutionState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.roster.model.RoleRoster;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.win.rules.StandardWinRules;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;

class NightResolverTest {
    private record TestFact(String value) implements net.methanium.veiled.game.history.HistoryFact {}
    @Test
    void invalidatedLockedChoiceIsNotRecordedAsNoEffect() {
        var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "washerwoman");
        var actor = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(actor, "imp_kill");
        var intent = new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(actor.id(), ability.instanceId(),
            new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget());
        var action = new net.methanium.veiled.game.mechanics.action.intent.LockedNightAction(actor.id(), ability, intent, null,
            session.round(), session.round(), actor.roleGeneration() + 1, 0, null, null,
            net.methanium.veiled.game.mechanics.death.life.LifeBoundary.capture(actor));
        var result = new AbilityExecutor(session).executeLocked(action);
        session.effects().apply(List.of(result), DeathCause.ABILITY);
        var record = resolutionRecord(session, action.executionId());
        assertEquals(net.methanium.veiled.game.history.action.ActionResolutionStatus.INVALIDATED, record.status());
    }

    @Test
    void terminalAbandonmentRecordsQueuedResolution() {
        var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "washerwoman");
        var actor = session.players().getFirst();
        var ability = ExpandedRoleTestSupport.ability(actor, "imp_kill");
        var result = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(ability,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(actor.id(), ability.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()),
            new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator(), true);
        session.resolution().enqueueResolutions(List.of(result), DeathCause.ABILITY);
        session.beginGameEnd();
        var record = resolutionRecord(session, result.executionId());
        assertEquals(net.methanium.veiled.game.history.action.ActionResolutionStatus.INTERRUPTED, record.status());
        assertEquals(net.methanium.veiled.game.history.action.ActionInterruption.Stage.EVALUATION, record.interruption().stage());
        assertFalse(record.interruption().effectsApplied());
    }

    @Test
    void protectedAttackDoesNotClaimADeath() {
        var session = ExpandedRoleTestSupport.session("imp", "monk", "chef", "washerwoman");
        var attacker = session.players().get(0);
        var protector = session.players().get(1);
        var victim = session.players().get(2);
        var attackAbility = ExpandedRoleTestSupport.ability(attacker, "imp_kill");
        var protectAbility = ExpandedRoleTestSupport.ability(protector, "monk_protect");
        var attack = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        attack.lethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt(attacker.id(), victim.id(), "imp_kill"));
        var protection = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        protection.protect(new net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect(protector.id(), victim.id(), "monk_protect"));
        var result = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(attackAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(attacker.id(), attackAbility.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), attack, true);
        var defense = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(protectAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(protector.id(), protectAbility.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), protection, true);
        session.effects().apply(List.of(result, defense), DeathCause.ABILITY);
        assertTrue(victim.alive());
        var record = resolutionRecord(session, result.executionId());
        assertEquals(net.methanium.veiled.game.history.action.ActionResolutionStatus.NO_EFFECT, record.status());
        assertTrue(record.committedEffectFactIds().stream().noneMatch(id -> session.ledger().timeline().stream()
            .anyMatch(fact -> fact.id() == id && fact.value() instanceof net.methanium.veiled.game.mechanics.death.model.DeathRecord)));
    }

    @Test
    void simultaneousAttacksLinkOnlyTheirOwnDeath() {
        var session = ExpandedRoleTestSupport.session("imp", "poisoner", "chef", "washerwoman");
        var first = session.players().get(0);
        var second = session.players().get(1);
        var firstAbility = ExpandedRoleTestSupport.ability(first, "imp_kill");
        var secondAbility = ExpandedRoleTestSupport.ability(second, "poisoner_poison");
        var firstEffects = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        var secondEffects = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        firstEffects.lethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt(first.id(), session.players().get(2).id(), "imp_kill"));
        secondEffects.lethal(new net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt(second.id(), session.players().get(3).id(), "poisoner_poison"));
        var firstResult = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(firstAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(first.id(), firstAbility.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), firstEffects, true);
        var secondResult = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(secondAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(second.id(), secondAbility.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), secondEffects, true);
        session.effects().apply(List.of(firstResult, secondResult), DeathCause.ABILITY);
        for (var pair : List.of(java.util.Map.entry(firstResult, session.players().get(2)), java.util.Map.entry(secondResult, session.players().get(3)))) {
            var record = session.ledger().timeline().stream().map(fact -> fact.value())
                .filter(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::isInstance)
                .map(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::cast)
                .filter(value -> value.executionId().equals(pair.getKey().executionId())).findFirst().orElseThrow();
            var deaths = session.ledger().timeline().stream().filter(fact -> record.committedEffectFactIds().contains(fact.id()))
                .map(fact -> fact.value()).filter(net.methanium.veiled.game.mechanics.death.model.DeathRecord.class::isInstance)
                .map(net.methanium.veiled.game.mechanics.death.model.DeathRecord.class::cast).toList();
            assertEquals(1, deaths.size());
            assertEquals(pair.getValue().id(), deaths.getFirst().victim());
        }
    }

    @Test
    void committedFactsBelongToTheirOwnActionInABatch() {
        var session = ExpandedRoleTestSupport.session("monk", "poisoner", "imp", "chef");
        var first = session.players().get(0);
        var second = session.players().get(1);
        var firstAbility = ExpandedRoleTestSupport.ability(first, "monk_protect");
        var secondAbility = ExpandedRoleTestSupport.ability(second, "poisoner_poison");
        var firstEffects = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        var secondEffects = new net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator();
        firstEffects.causalFact(new TestFact("first effect"));
        secondEffects.causalFact(new TestFact("second effect"));
        var firstResult = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(firstAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(first.id(), firstAbility.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), firstEffects, true);
        var secondResult = new net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution(secondAbility,
            new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(second.id(), secondAbility.instanceId(),
                new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()), secondEffects, true);
        new EffectResolver(session).apply(List.of(firstResult, secondResult), DeathCause.ABILITY);
        var records = session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::cast).toList();
        assertEquals(2, records.size());
        for (int i = 0; i < 2; i++) {
            var record = records.get(i);
            assertEquals(1, record.committedEffectFactIds().size());
            long id = record.committedEffectFactIds().getFirst();
            var fact = session.ledger().timeline().stream().filter(value -> value.id() == id).findFirst().orElseThrow();
            assertEquals(new TestFact(i == 0 ? "first effect" : "second effect"), fact.value());
        }
    }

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
    void informationModifiersResolveAgainstTheSameStepSnapshot() {
        for (boolean reversed : List.of(false, true)) {
            var roles = reversed
                ? List.of("devourer", "poisoner", "monk", "soldier", "spy", "imp")
                : List.of("poisoner", "devourer", "monk", "soldier", "spy", "imp");
            var session = ExpandedRoleTestSupport.session(roles.toArray(String[]::new));
            var poisoner = session.players().stream().filter(player -> player.role().definition().id().equals("poisoner"))
                .findFirst().orElseThrow();
            var devourer = session.players().stream().filter(player -> player.role().definition().id().equals("devourer"))
                .findFirst().orElseThrow();
            SessionTestAccess.beginLaterNight(session, 0);
            var poison = ExpandedRoleTestSupport.ability(poisoner, "poisoner_poison");
            var devour = ExpandedRoleTestSupport.ability(devourer, "devourer_devour");
            var intents = Map.of(
                poison.instanceId(), new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(poisoner.id(),
                    poison.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget(devourer.id())),
                devour.instanceId(), new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(devourer.id(),
                    devour.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.PlayerTarget(poisoner.id())));

            intents.values().forEach(intent -> session.actions().select(intent.actorId(), intent.abilityInstanceId(), intent.target()));
            session.actions().forceResolveNightDecisions();
            new NightResolver(session, new AbilityExecutor(session), session.effects()).resolve(NightAdmissionTestAccess.lockAllAndSnapshot(session));

            assertTrue(session.statuses().find(devourer, net.methanium.veiled.game.content.core.CoreStatuses.POISONED,
                poisoner.id()).isPresent());
            assertTrue(session.statuses().find(poisoner, net.methanium.veiled.game.content.core.CoreStatuses.DEVOURED,
                devourer.id()).isPresent());
        }
    }

    @Test
    void terminalCheckWaitsUntilMechanicalStepsFinish() {
        GameSession session = session();
        PlayerTestAccess.setRole(session.players().get(0), new RoleInstance(badRole()));
        PlayerTestAccess.setRole(session.players().get(1), new RoleInstance(goodRole()));
        PlayerTestAccess.setRole(session.players().get(2), new RoleInstance(goodRole()));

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
            net.methanium.veiled.game.mechanics.win.rules.RoleWinRule win) {
        return new RoleDefinition(id, "", "", team, archetype, List.of(), RosterModifiers.NONE,
            List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE, List.of(win), List.of());
    }

    private static GameSession session() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(2, 0, 0, 1), TestSessionFactory.allRoleIds());
        var config = TestSessionFactory.fastConfig().build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(2, 0, 0, 1));
        var map = TestSessionFactory.testMap();
        return TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
    }

    private static GameSession sessionWithoutWinCondition() {
        List<UUID> ids = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var rosterConfiguration = new net.methanium.veiled.game.content.role.roster.model.RosterConfiguration(
            new RosterCounts(4, 0, 0, 0), TestSessionFactory.allRoleIds());
        var config = TestSessionFactory.fastConfig().build();
        var roster = new RoleRoster(Map.of(), List.of(), new RosterCounts(4, 0, 0, 0));
        var map = TestSessionFactory.testMap();
        GameSession session = TestSessionFactory.create(MatchId.create(), config, rosterConfiguration, ids, map, roster);
        for (int index = 0; index < session.players().size(); index++) {
            var player = session.players().get(index);
            PlayerTestAccess.setRole(player, new RoleInstance(new RoleDefinition(
                "neutral_" + player.id(), "", "", index == 0 ? Team.BAD : Team.GOOD,
                index == 0 ? RoleArchetype.INSTIGATOR : RoleArchetype.VILLAGER, List.of(),
                RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), RoleSetupHooks.NONE,
                List.of(), List.of())));
        }
        return session;
    }
    private static net.methanium.veiled.game.history.action.ActionResolutionRecord resolutionRecord(
            GameSession session, net.methanium.veiled.game.history.action.ActionExecutionId executionId) {
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::isInstance)
            .map(net.methanium.veiled.game.history.action.ActionResolutionRecord.class::cast)
            .filter(value -> value.executionId().equals(executionId)).findFirst().orElseThrow();
    }

}
