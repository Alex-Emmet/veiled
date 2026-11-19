package net.methanium.veiled.game.action;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;
import net.methanium.veiled.game.mechanics.ability.target.TargetRule;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;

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
    void unsatisfiableCustomRuleHasBoundedWorstCaseWork() {
        var session = TestSessionFactory.createConfiguredRoles(TestSessionFactory.allRoleIds().stream().sorted()
            .limit(20).toArray(String[]::new));
        var actor = session.playersBySeat().getFirst();
        var validations = new AtomicInteger();
        TargetRule impossible = (context, target) -> { validations.incrementAndGet(); return false; };
        var ability = eventAbility("impossible", impossible);

        assertFalse(AbilityTargetValidator.hasLegalTarget(session, actor, ability,
            TargetSpec.exactlyPlayers(10, true, true)));
        org.junit.jupiter.api.Assertions.assertTrue(validations.get() <= 10_000);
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
