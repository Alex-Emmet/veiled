package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityDefinition;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityTargetValidator;
import net.methanium.veiled.game.ability.TargetRule;
import net.methanium.veiled.game.ability.TargetRules;
import net.methanium.veiled.game.ability.TargetSpec;

class AbilityTargetAvailabilityTest {
    @Test
    void exactLivingPlayerAvailabilityUsesAFeasibleWitnessWithoutCombinationSearch() {
        var session = fivePlayerSession();
        var actor = session.playersBySeat().getFirst();
        var definition = new AbilityDefinition("witness", "test", "test",
            net.methanium.veiled.game.ability.AbilityTrigger.ON_ABILITY_RESOLVED,
            net.methanium.veiled.game.ability.ActionWindow.NONE,
            net.methanium.veiled.game.ability.ResolutionTiming.IMMEDIATE,
            net.methanium.veiled.game.ability.ResolutionStep.POST_LETHAL,
            net.methanium.veiled.game.ability.DeliveryTiming.IMMEDIATE,
            net.methanium.veiled.game.ability.ConsumptionTiming.ON_SUCCESS,
            net.methanium.veiled.game.ability.UseResetPolicy.NEVER,
            net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_OR_DEAD,
            net.methanium.veiled.game.ability.PendingActionDeathPolicy.RESOLVE_AFTER_DEATH,
            1, TargetRules.exactlyLivingPlayers(3, false), (context, intent, output) -> true);
        var ability = new AbilityInstance(definition);

        assertTrue(AbilityTargetValidator.hasLegalTarget(session, actor, ability,
            TargetSpec.exactlyPlayers(3, true, false)));
    }

    @Test
    void unsatisfiableCustomRuleHasBoundedWorstCaseWork() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.allRoleIds().stream().sorted()
            .limit(20).toArray(String[]::new));
        var actor = session.playersBySeat().getFirst();
        var validations = new AtomicInteger();
        TargetRule impossible = (context, target) -> { validations.incrementAndGet(); return false; };
        var definition = new AbilityDefinition("impossible", "test", "test",
            net.methanium.veiled.game.ability.AbilityTrigger.ON_ABILITY_RESOLVED,
            net.methanium.veiled.game.ability.ActionWindow.NONE,
            net.methanium.veiled.game.ability.ResolutionTiming.IMMEDIATE,
            net.methanium.veiled.game.ability.ResolutionStep.POST_LETHAL,
            net.methanium.veiled.game.ability.DeliveryTiming.IMMEDIATE,
            net.methanium.veiled.game.ability.ConsumptionTiming.ON_SUCCESS,
            net.methanium.veiled.game.ability.UseResetPolicy.NEVER,
            net.methanium.veiled.game.ability.OwnerLifePolicy.ALIVE_OR_DEAD,
            net.methanium.veiled.game.ability.PendingActionDeathPolicy.RESOLVE_AFTER_DEATH,
            1, impossible, (context, intent, output) -> true);
        var ability = new AbilityInstance(definition);

        assertFalse(AbilityTargetValidator.hasLegalTarget(session, actor, ability,
            TargetSpec.exactlyPlayers(10, true, true)));
        org.junit.jupiter.api.Assertions.assertTrue(validations.get() <= 10_000);
    }

    private static GameSession fivePlayerSession() {
        return TestSessionFactory.createConfiguredRoles("imp", "monk", "saint", "chef", "washerwoman");
    }
}
