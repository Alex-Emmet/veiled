package net.methanium.veiled.game.action;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.ability.target.TargetFeasibility.State;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;

class AbilityTargetAvailabilityTest {
    @Test
    void exactLivingPlayerAvailabilityUsesAFeasibleWitnessWithoutCombinationSearch() {
        var session = fivePlayerSession();
        var actor = session.playersBySeat().getFirst();
        var ability = eventAbility("witness", TargetRules.exactlyLivingPlayers(3, false));

        assertTrue(AbilityTargetValidator.hasLegalTarget(session, actor, ability,
            TargetSpec.exactlyPlayers(3, true, false)));
    }

    @Test
    void aWitnessBeyondTheFormerLimitRemainsPendingUntilFound() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.allRoleIds().stream().sorted()
            .limit(18).toArray(String[]::new));
        var seats = session.playersBySeat();
        var actor = seats.getFirst();
        var last = seats.subList(12, 18).stream().map(player -> player.id()).toList();
        var validations = new AtomicInteger();
        var ability = eventAbility("late_witness", (context, target) -> {
            validations.incrementAndGet();
            return ((AbilityTarget.PlayerListTarget) target).players().equals(last);
        });
        var spec = TargetSpec.exactlyPlayers(6, true, true);
        var search = AbilityTargetValidator.beginFeasibility(session, actor, ability, spec);

        assertEquals(State.PENDING, search.advance(new ResolutionWorkBudget(0)));
        assertEquals(State.PENDING, search.advance(new ResolutionWorkBudget(10_000)));
        assertEquals(10_000, validations.get());
        assertEquals(State.YES, search.advance(new ResolutionWorkBudget(20_000)));
        assertTrue(AbilityTargetValidator.hasLegalTarget(session, actor, ability, spec));
    }

    @Test
    void lifeChangesInvalidateTheCursorAndItsWitness() {
        var session = fivePlayerSession();
        var seats = session.playersBySeat();
        var actor = seats.getFirst();
        var witness = seats.getLast();
        var ability = eventAbility("life_change", (context, target) ->
            ((AbilityTarget.PlayerListTarget) target).players().equals(java.util.List.of(witness.id())));
        var spec = TargetSpec.exactlyPlayers(1, true, false);
        var search = AbilityTargetValidator.beginFeasibility(session, actor, ability, spec);

        assertEquals(State.PENDING, search.advance(new ResolutionWorkBudget(1)));
        witness.markDead();
        assertEquals(State.NO, search.advance(new ResolutionWorkBudget(10)));
        witness.revive();
        assertEquals(State.YES, search.advance(new ResolutionWorkBudget(10)));
    }

    private static AbilityInstance eventAbility(String id, TargetRule rule) {
        var definition = net.methanium.veiled.game.fixtures.TestAbilityDefinition.create(id, "test", "test",
            net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger.ON_ABILITY_RESOLVED,
            net.methanium.veiled.game.mechanics.ability.policy.ActionWindow.NONE,
            net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming.IMMEDIATE,
            net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.POST_LETHAL,
            net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy.ALIVE_OR_DEAD,
            rule, TargetSpec.none(), net.methanium.veiled.game.mechanics.ability.policy.TriggerInteraction.AUTOMATIC);
        return new AbilityInstance(definition);
    }

    private static GameSession fivePlayerSession() {
        return TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef", "washerwoman");
    }
}
