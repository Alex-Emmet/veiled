package net.methanium.veiled.game;

import net.methanium.veiled.game.role.Team;
import net.methanium.veiled.game.role.RoleArchetype;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTrigger;
import net.methanium.veiled.game.ability.ActionWindow;
import net.methanium.veiled.game.ability.ResolutionTiming;
import net.methanium.veiled.game.ability.ResolutionStep;
import net.methanium.veiled.game.ability.DeliveryTiming;
import net.methanium.veiled.game.ability.ConsumptionTiming;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.ability.OwnerLifePolicy;
import net.methanium.veiled.game.ability.PendingActionDeathPolicy;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.AbilityIntent;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.action.EffectResolver;
import net.methanium.veiled.game.action.LethalAttempt;
import net.methanium.veiled.game.action.ResolutionAccumulator;
import net.methanium.veiled.game.action.StatusApplication;
import net.methanium.veiled.game.death.AttackKind;
import net.methanium.veiled.game.history.ExecutionRecord;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;
import net.methanium.veiled.game.status.StatusRegistry;
import net.methanium.veiled.game.win.WinConditionEvaluator;

class PoisonSemanticsTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        net.methanium.veiled.game.development.DevelopmentAbilities.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void poisonMakesInformationUnreliable() {
        GameSession session = TestSessionFactory.create(3);
        var players = session.players();
        players.forEach(player -> player.setRole(new RoleInstance(RoleRegistry.get("empath"))));
        var empath = players.getFirst();
        session.statuses().apply(new StatusApplication(empath.id(), empath.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.action.EffectProvenance(empath.id(), UUID.randomUUID(), "test_poison"));
        var ability = new AbilityInstance(AbilityRegistry.get("empath_info"));
        empath.abilities().add(ability);

        AbilityResolution result = new AbilityExecutor(session).execute(
            new AbilityIntent(empath.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertTrue(result.effects().unreliableInformationForced());
    }

    @Test
    void poisonSuppressesMechanicalEffectsButConsumesSuccessfulUse() {
        GameSession session = TestSessionFactory.create(2);
        var actor = session.players().getFirst();
        var target = session.players().get(1);
        actor.setRole(new RoleInstance(RoleRegistry.get("mayor")));
        target.setRole(new RoleInstance(RoleRegistry.get("empath")));
        session.statuses().apply(new StatusApplication(actor.id(), actor.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.action.EffectProvenance(actor.id(), UUID.randomUUID(), "test_poison"));
        var definition = new AbilityDefinition("poison_test_mechanical", "", "", AbilityTrigger.ACTIVE_NIGHT,
            ActionWindow.NIGHT, ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.CANCEL_ON_DEATH, 1, TargetRules.NONE, (context, intent, effects) -> {
                effects.protect(new net.methanium.veiled.game.action.ProtectionEffect(
                    intent.actorId(), target.id(), "test"));
                return true;
            });
        var ability = new AbilityInstance(definition);
        actor.abilities().add(ability);

        AbilityResolution result = new AbilityExecutor(session).execute(
            new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertTrue(result.successful());
        assertEquals(0, result.effects().protections().size());
        assertEquals(0, ability.usesRemaining());
    }

    @Test
    void poisonDoesNotDisableRoleModifier() {
        GameSession session = TestSessionFactory.create(2);
        var soldier = session.players().getFirst();
        var attacker = session.players().get(1);
        soldier.setRole(new RoleInstance(RoleRegistry.get("soldier")));
        attacker.setRole(new RoleInstance(RoleRegistry.get("imp")));
        session.statuses().apply(new StatusApplication(soldier.id(), soldier.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.action.EffectProvenance(soldier.id(), UUID.randomUUID(), "test_poison"));
        var ability = new AbilityInstance(AbilityRegistry.get("test_kill"));
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.lethal(new LethalAttempt(attacker.id(), soldier.id(), "test_kill", AttackKind.DEMON_NIGHT_KILL,
            net.methanium.veiled.game.action.LethalPolicy.NORMAL));

        new EffectResolver(session).apply(List.of(new AbilityResolution(ability,
            new AbilityIntent(attacker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), effects, true)),
            DeathCause.NIGHT_KILL);

        assertTrue(soldier.alive());
    }

    @Test
    void poisonDoesNotDisableRoleWinRule() {
        GameSession session = TestSessionFactory.create(3);
        var saint = session.players().getFirst();
        saint.setRole(new RoleInstance(RoleRegistry.get("saint")));
        saint.role().memory().set(net.methanium.veiled.game.core.CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, true);
        session.players().get(1).setRole(new RoleInstance(RoleRegistry.get("empath")));
        session.players().get(2).setRole(new RoleInstance(RoleRegistry.get("empath")));
        session.statuses().apply(new StatusApplication(saint.id(), saint.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.action.EffectProvenance(saint.id(), UUID.randomUUID(), "test_poison"));
        saint.markDead();
        session.ledger().execution(ExecutionRecord.successful(1, 0, saint.id(),
            new net.methanium.veiled.game.history.RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals("saint_executed", outcome.ruleId());
    }
}
