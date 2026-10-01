package net.methanium.veiled.game;

import static net.methanium.veiled.game.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.ability.*;
import net.methanium.veiled.game.core.CoreMemoryKeys;
import net.methanium.veiled.game.history.RegistrationCheckRecord;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.role.*;

class KlutzMastermindTest {
    @Test
    void klutzExecutionWaitsForPublicChoiceAndResolvesRegistrationExactlyOnce() {
        for (boolean evil : List.of(true, false)) {
            var session = session("klutz", "monk", "chef", "imp", "poisoner");
            var counter = new AtomicInteger();
            var target = session.players().get(1);
            var original = target.role().definition();
            assign(session, target, new RoleDefinition(original.id(), original.text(), Team.GOOD, RoleArchetype.VILLAGER,
                original.abilityIds(), RosterModifiers.NONE, List.of(), List.of(),
                List.of(RoleModifierBinding.persistsAfterDeath((context, identity) -> {
                    counter.incrementAndGet();
                    return List.of(new RegistrationIdentity(evil ? "imp" : "monk", evil ? Team.BAD : Team.GOOD,
                        evil ? RoleArchetype.INSTIGATOR : RoleArchetype.VILLAGER));
                })), List.of(), original.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
            var owner = session.players().getFirst();
            session.executePlayer(owner.id());
            assertFalse(session.resolution().stable());
            assertTrue(session.execution().hasPending());
            assertNull(session.outcome());
            var prompt = session.prompts().pending().iterator().next();
            assertEquals(PromptVisibility.PUBLIC, prompt.visibility());
            var ability = ability(owner, "klutz_choice");
            assertFalse(AbilityTargetValidator.valid(session, owner, ability, prompt.targetSpec(), target(session, 0)));
            session.prompts().answer(owner.id(), prompt.promptId(), target(session, 1));
            assertTrue(session.resolution().stable());
            assertFalse(session.execution().hasPending());
            assertEquals(1, counter.get());
            assertEquals(1, session.ledger().publicActions().size());
            assertEquals(1, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof RegistrationCheckRecord).count());
            for (int sample = 0; sample < 3; sample++) {
                var outcome = session.winConditions().evaluate();
                if (evil) assertEquals("klutz_chose_evil", outcome.orElseThrow().ruleId());
                else assertTrue(outcome.isEmpty());
            }
            assertEquals(1, counter.get());
        }
    }

    @Test
    void mastermindActivatesAfterDeathEffectsButNotScarletWomanSuccession() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        session.executePlayer(session.players().get(1).id());
        assertTrue(session.resolution().stable());
        assertEquals(session.round(), session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).orElseThrow());
        assertTrue(session.winConditions().evaluate().isEmpty());
        var scarlet = session("mastermind", "imp", "scarlet_woman", "monk", "chef", "soldier");
        scarlet.executePlayer(scarlet.players().get(1).id());
        assertEquals("imp", scarlet.players().get(2).role().definition().id());
        assertTrue(scarlet.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
    }

    @Test
    void mastermindActivationWaitsForAllExecutionDeathPrompts() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        var imp = session.players().get(1);
        imp.abilities().add(session.newAbilityInstance(imp, session.content().ability("klutz_choice")));
        session.executePlayer(imp.id());
        assertTrue(session.prompts().hasPending());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        var prompt = session.prompts().pending().iterator().next();
        session.prompts().answer(imp.id(), prompt.promptId(), target(session, 2));
        assertTrue(session.resolution().stable());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isPresent());
    }

    @Test
    void anotherSuppressionPreventsMastermindActivation() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        var monk = session.players().get(2);
        var role = monk.role().definition();
        assign(session, monk, new RoleDefinition(role.id(), role.text(), role.team(), role.archetype(), role.abilityIds(),
            RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), role.scores(), RoleSetupHooks.NONE, List.of(),
            List.of(new net.methanium.veiled.game.win.WinSuppressionRule("other_hold",
                java.util.Set.of(net.methanium.veiled.game.win.StandardWinRules.GOOD_NO_INSTIGATOR_ID), context -> true))));
        session.executePlayer(session.players().get(1).id());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
    }

    @Test
    void mastermindAlreadyDeadCannotActivateButActivatedEffectPersistsThroughDeath() {
        var inactive = session("mastermind", "imp", "monk", "chef", "soldier");
        inactive.players().getFirst().markDead();
        inactive.executePlayer(inactive.players().get(1).id());
        assertTrue(inactive.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        assertEquals(net.methanium.veiled.game.win.StandardWinRules.GOOD_NO_INSTIGATOR_ID, inactive.winConditions().evaluate().orElseThrow().ruleId());
        var session = session("mastermind", "imp", "monk", "chef", "soldier", "slayer");
        session.executePlayer(session.players().get(1).id());
        session.players().getFirst().markDead();
        session.executePlayer(session.players().get(2).id());
        assertTrue(session.winConditions().evaluate().isEmpty());
        assertFalse(session.players().getFirst().role().memory().getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false));
        session.advanceRound();
        session.executePlayer(session.players().get(3).id());
        assertEquals("mastermind_execution", session.winConditions().evaluate().orElseThrow().ruleId());
    }

    @Test
    void noExecutionInFollowingMeetingClearsHoldAndResumesGoodVictory() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        session.executePlayer(session.players().get(1).id());
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), 1));
        assertTrue(session.winConditions().evaluate().isEmpty());
        session.advanceRound();
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), 0));
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        assertEquals(net.methanium.veiled.game.win.StandardWinRules.GOOD_NO_INSTIGATOR_ID, session.winConditions().evaluate().orElseThrow().ruleId());
        assertEquals(2, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof net.methanium.veiled.game.history.WinSuppressionRecord).count());
    }
}
