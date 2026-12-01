package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;
import net.methanium.veiled.game.mechanics.action.resolution.EffectResolver;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.resolution.ResolutionAccumulator;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;
import net.methanium.veiled.game.history.life.ExecutionRecord;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.mechanics.status.StatusRegistry;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;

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
        players.forEach(player -> PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get("empath"))));
        var empath = players.getFirst();
        session.statuses().apply(new StatusApplication(empath.id(), empath.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(empath.id(), UUID.randomUUID(), "test_poison"));
        var ability = new AbilityInstance(AbilityRegistry.get("empath_info"));
        PlayerTestAccess.addAbility(empath, ability);

        AbilityResolution result = new AbilityExecutor(session).execute(
            new AbilityIntent(empath.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertTrue(result.effects().unreliableInformationForced());
    }

    @Test
    void poisonPreservesMechanicalEffectsAndConsumesSuccessfulUse() {
        GameSession session = TestSessionFactory.create(2);
        var actor = session.players().getFirst();
        var target = session.players().get(1);
        PlayerTestAccess.setRole(actor, new RoleInstance(RoleRegistry.get("mayor")));
        PlayerTestAccess.setRole(target, new RoleInstance(RoleRegistry.get("empath")));
        session.statuses().apply(new StatusApplication(actor.id(), actor.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(actor.id(), UUID.randomUUID(), "test_poison"));
        var definition = new AbilityDefinition("poison_test_mechanical", "", "", AbilityTrigger.ACTIVE_NIGHT,
            ActionWindow.NIGHT, ResolutionTiming.IMMEDIATE, ResolutionStep.CONTROL, DeliveryTiming.IMMEDIATE,
            ConsumptionTiming.ON_SUCCESS, UseResetPolicy.NEVER, OwnerLifePolicy.ALIVE_ONLY,
            PendingActionDeathPolicy.CANCEL_ON_DEATH, 1, TargetRules.NONE, (context, intent, effects) -> {
                effects.protect(new net.methanium.veiled.game.mechanics.action.effect.life.ProtectionEffect(
                    intent.actorId(), target.id(), "test"));
                return true;
            });
        var ability = new AbilityInstance(definition);
        PlayerTestAccess.addAbility(actor, ability);

        AbilityResolution result = new AbilityExecutor(session).execute(
            new AbilityIntent(actor.id(), ability.instanceId(), new AbilityTarget.NoTarget()), null);

        assertTrue(result.successful());
        assertEquals(1, result.effects().protections().size());
        assertEquals(0, ability.usesRemaining());
    }

    @Test
    void poisonDoesNotDisableRoleModifier() {
        GameSession session = TestSessionFactory.create(2);
        var soldier = session.players().getFirst();
        var attacker = session.players().get(1);
        PlayerTestAccess.setRole(soldier, new RoleInstance(RoleRegistry.get("soldier")));
        PlayerTestAccess.setRole(attacker, new RoleInstance(RoleRegistry.get("imp")));
        session.statuses().apply(new StatusApplication(soldier.id(), soldier.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(soldier.id(), UUID.randomUUID(), "test_poison"));
        var ability = new AbilityInstance(AbilityRegistry.get("test_kill"));
        ResolutionAccumulator effects = new ResolutionAccumulator();
        effects.lethal(new LethalAttempt(attacker.id(), soldier.id(), "test_kill", AttackKind.DEMON_NIGHT_KILL,
            net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy.NORMAL));

        new EffectResolver(session).apply(List.of(new AbilityResolution(ability,
            new AbilityIntent(attacker.id(), ability.instanceId(), new AbilityTarget.NoTarget()), effects, true)),
            DeathCause.NIGHT_KILL);

        assertTrue(soldier.alive());
    }

    @Test
    void poisonDoesNotDisableRoleWinRule() {
        GameSession session = TestSessionFactory.create(3);
        var saint = session.players().getFirst();
        PlayerTestAccess.setRole(saint, new RoleInstance(RoleRegistry.get("saint")));
        saint.role().memory().set(net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys.SAINT_EXECUTION_QUALIFIED, true);
        PlayerTestAccess.setRole(session.players().get(1), new RoleInstance(RoleRegistry.get("empath")));
        PlayerTestAccess.setRole(session.players().get(2), new RoleInstance(RoleRegistry.get("empath")));
        session.statuses().apply(new StatusApplication(saint.id(), saint.id(), StatusRegistry.POISONED, 1),
            new net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance(saint.id(), UUID.randomUUID(), "test_poison"));
        saint.markDead();
        session.ledger().execution(ExecutionRecord.successful(1, 0, saint.id(),
            new net.methanium.veiled.game.history.role.RoleSnapshot("saint", Team.GOOD, RoleArchetype.BURDENER), 1L, null));

        var outcome = new WinConditionEvaluator(session).evaluate().orElseThrow();

        assertEquals("saint_executed", outcome.ruleId());
    }
}
