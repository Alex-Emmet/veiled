package net.methanium.veiled.game.role.protection;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;
import net.methanium.veiled.game.fixtures.FakeMatchHost;

import net.methanium.veiled.server.match.*;

import net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTargetValidator;

import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.content.core.roles.state.CoreMemoryKeys;
import net.methanium.veiled.game.history.information.RegistrationCheckRecord;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.knowledge.information.registration.RegistrationIdentity;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;

class KlutzMastermindTest {
    @Test
    void mastermindFollowingExecutionResolvesThroughMeetingVoting() {
        var base = session("mastermind", "imp", "monk", "chef", "soldier", "slayer", "steward");
        var players = new java.util.LinkedHashMap<java.util.UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        var hands = new net.methanium.veiled.game.mechanics.meeting.HandStateService();
        var session = new GameSession(base.matchId(), new FakeMatchHost(), base.config(), base.rosterConfiguration(),
            base.map(), players, base.roster(), 0, hands, new net.methanium.veiled.debug.InMemoryMatchAuditStore(),
            ContentCatalog.fromRegistries());
        session.players().forEach(player -> assign(session, player, player.role().definition()));
        session.executePlayer(session.players().get(1).id());
        assertTrue(session.winConditions().evaluate().isEmpty());
        SessionTestAccess.advanceRound(session);
        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();
        var nominee = session.players().get(2);
        session.players().forEach(player -> hands.set(player.id(), net.methanium.veiled.game.mechanics.meeting.HandState.UP));
        session.nominate(session.players().get(3).id(), nominee.id());
        long tick = net.methanium.veiled.game.fixtures.TestSessionFactory.finishNominationVote(session);
        assertEquals(net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION, session.meeting().state());
        for (int step = 0; step < 10 && nominee.alive(); step++) {
            tick += Math.max(1, session.meeting().remainingTicks(tick));
            session.tick(tick);
        }
        assertFalse(nominee.alive());
        assertEquals(Team.BAD, session.outcome().winningTeam());
        assertEquals("mastermind_execution", session.outcome().ruleId());
        assertEquals(2, session.ledger().executions().size());
    }

    @Test
    void higherPriorityWinningClaimPreventsMastermindActivation() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        var monk = session.players().get(2);
        var role = monk.role().definition();
        assign(session, monk, new RoleDefinition(role.id(), role.text(), role.team(), role.archetype(), role.abilityIds(),
            RosterModifiers.NONE, List.of(), List.of(), List.of(), List.of(), role.scores(), RoleSetupHooks.NONE,
            List.of(new net.methanium.veiled.game.mechanics.win.rules.RoleWinRule("competing_override", "win.veiled.klutz.chose_evil",
                net.methanium.veiled.game.mechanics.win.model.WinPriority.ROLE_OVERRIDE,
                net.methanium.veiled.game.mechanics.win.model.WinRecipient.BAD, context -> true)), List.of()));
        session.executePlayer(session.players().get(1).id());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        assertEquals("competing_override", session.winConditions().evaluateIgnoringSuppressions(java.util.Set.of("mastermind_hold"))
            .orElseThrow().ruleId());
        assertEquals("competing_override", session.winConditions().evaluate().orElseThrow().ruleId());
        assertTrue(session.ledger().timeline().stream().noneMatch(fact -> fact.value() instanceof
            net.methanium.veiled.game.history.outcome.WinSuppressionRecord));
    }

    @Test
    void klutzExecutionKeepsPrivateChoiceAndResolvesRegistrationExactlyOnce() {
        for (boolean evil : List.of(true, false)) {
            var session = session("klutz", "monk", "chef", "imp", "poisoner");
            SessionTestAccess.beginFreeDay(session, 0);
            var counter = new AtomicInteger();
            var target = session.players().get(1);
            var original = target.role().definition();
            assign(session, target, new RoleDefinition(original.id(), original.text(), Team.GOOD, RoleArchetype.VILLAGER,
                original.abilityIds(), RosterModifiers.NONE, List.of(), List.of(),
                List.of(RoleModifierBinding.persistsAfterDeath("test_registration", (context, identity) -> {
                    counter.incrementAndGet();
                    return List.of(new RegistrationIdentity(evil ? "imp" : "monk", evil ? Team.BAD : Team.GOOD,
                        evil ? RoleArchetype.INSTIGATOR : RoleArchetype.VILLAGER));
                })), List.of(), original.scores(), RoleSetupHooks.NONE, List.of(), List.of()));
            var owner = session.players().getFirst();
            session.executePlayer(owner.id());
            assertTrue(session.resolution().stable());
            assertFalse(session.execution().hasPending());
            assertNull(session.outcome());
            var prompt = session.choices().pending().getFirst().input();
            assertEquals(PromptVisibility.PRIVATE, prompt.visibility());
            var ability = ability(owner, "klutz_choice");
            assertFalse(AbilityTargetValidator.valid(session, owner, ability, prompt.targetSpec(), target(session, 0)));
            session.answerPrompt(owner.id(), prompt.promptId(), target(session, 1));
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
        SessionTestAccess.beginFreeDay(session, 0);
        var imp = session.players().get(1);
        PlayerTestAccess.addAbility(imp, session.newAbilityInstance(imp, session.content().ability("klutz_choice")));
        session.executePlayer(imp.id());
        assertFalse(session.prompts().hasPending());
        assertEquals(1, session.choices().pending().size());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        var prompt = session.choices().pending().getFirst().input();
        session.answerPrompt(imp.id(), prompt.promptId(), target(session, 2));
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
            List.of(new net.methanium.veiled.game.mechanics.win.rules.WinSuppressionRule("other_hold",
                java.util.Set.of(net.methanium.veiled.game.mechanics.win.rules.StandardWinRules.GOOD_NO_INSTIGATOR_ID), context -> true))));
        session.executePlayer(session.players().get(1).id());
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
    }

    @Test
    void mastermindAlreadyDeadCannotActivateButActivatedEffectPersistsThroughDeath() {
        var inactive = session("mastermind", "imp", "monk", "chef", "soldier");
        inactive.players().getFirst().markDead();
        inactive.executePlayer(inactive.players().get(1).id());
        assertTrue(inactive.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        assertEquals(net.methanium.veiled.game.mechanics.win.rules.StandardWinRules.GOOD_NO_INSTIGATOR_ID, inactive.winConditions().evaluate().orElseThrow().ruleId());
        var session = session("mastermind", "imp", "monk", "chef", "soldier", "slayer");
        session.executePlayer(session.players().get(1).id());
        session.players().getFirst().markDead();
        session.executePlayer(session.players().get(2).id());
        assertTrue(session.winConditions().evaluate().isEmpty());
        assertFalse(session.players().getFirst().role().memory().getOrDefault(CoreMemoryKeys.MASTERMIND_EXECUTION_OCCURRED, false));
        SessionTestAccess.advanceRound(session);
        session.executePlayer(session.players().get(3).id());
        assertEquals("mastermind_execution", session.winConditions().evaluate().orElseThrow().ruleId());
    }

    @Test
    void noExecutionInFollowingMeetingClearsHoldAndResumesGoodVictory() {
        var session = session("mastermind", "imp", "monk", "chef", "soldier");
        session.executePlayer(session.players().get(1).id());
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), 1));
        assertTrue(session.winConditions().evaluate().isEmpty());
        SessionTestAccess.advanceRound(session);
        session.resolveEvent(new GameEvent.MeetingEnded(session.round(), 0));
        assertTrue(session.players().getFirst().role().memory().get(CoreMemoryKeys.MASTERMIND_ACTIVATION_ROUND).isEmpty());
        assertEquals(net.methanium.veiled.game.mechanics.win.rules.StandardWinRules.GOOD_NO_INSTIGATOR_ID, session.winConditions().evaluate().orElseThrow().ruleId());
        assertEquals(2, session.ledger().timeline().stream().filter(fact -> fact.value() instanceof net.methanium.veiled.game.history.outcome.WinSuppressionRecord).count());
    }
}
