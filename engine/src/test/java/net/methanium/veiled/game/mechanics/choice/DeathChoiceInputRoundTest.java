package net.methanium.veiled.game.mechanics.choice;

import static net.methanium.veiled.game.content.contract.LethalProductionContract.DECLARED_PRODUCTIONS;
import static net.methanium.veiled.game.content.contract.LethalProductionContract.LEGACY_PERMISSIVE;
import static net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.methanium.veiled.game.content.contract.LethalProductionContract;
import net.methanium.veiled.game.fixtures.SystemProperties;
import net.methanium.veiled.game.fixtures.TestSessionFactory;
import net.methanium.veiled.game.history.action.ActionResolutionRecord;
import net.methanium.veiled.game.history.action.ChoiceInputWindowChanged;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import org.junit.jupiter.api.Test;

final class DeathChoiceInputRoundTest {
    @Test void ordinaryAndDeferredInputOpenTogetherInEitherAnswerOrder() {
        for (boolean deferredFirst : List.of(true, false)) {
            var session = mixedNight(DECLARED_PRODUCTIONS);
            attack(session);

            var ordinary = session.prompts().pending().stream().findFirst().orElseThrow();
            var acquired = session.choices().pending().getFirst();
            var chainedOwner = session.players().get(3);
            assertEquals(session.players().get(1).id(), ordinary.player());
            assertEquals(session.players().getFirst().id(), acquired.owner());
            assertTrue(session.prompts().canAnswer(ordinary.player(), ordinary.promptId()));
            assertTrue(session.choices().canAnswer(acquired.owner(), acquired.id(), session.currentTick()));
            assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());

            if (deferredFirst) {
                session.answerPrompt(acquired.owner(), acquired.id(), target(session, 3));
                assertEquals(DeferredChoiceService.State.READY, acquired.state());
                assertTrue(chainedOwner.alive());
            }
            session.answerPrompt(ordinary.player(), ordinary.promptId(), target(session, 4));
            if (!deferredFirst) {
                advanceUntil(session, () -> session.choices().canAnswer(acquired.owner(), acquired.id(), session.currentTick()));
                session.answerPrompt(acquired.owner(), acquired.id(), target(session, 3));
            }

            advanceUntil(session, () -> session.choices().pending().stream().anyMatch(next ->
                next.owner().equals(chainedOwner.id()) && session.choices().canAnswer(next.owner(), next.id(), session.currentTick())));
            var next = session.choices().pending().getFirst();
            assertNotEquals(acquired.id(), next.id());
            assertEquals(acquired.timing().effectDue(), next.timing().effectDue());
            assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
            assertFalse(session.checkWinConditions());
            assertThrows(GameRuleException.class, () -> session.answerPrompt(acquired.owner(), acquired.id(), target(session, 4)));

            session.answerPrompt(next.owner(), next.id(), target(session, 4));
            advanceUntil(session, () -> session.choices().pending().isEmpty());
            var commitments = session.ledger().facts(DeferredChoiceCommitted.class);
            assertEquals(2, commitments.size());
            for (var commitment : commitments) {
                assertEquals(1, session.ledger().facts(ActionResolutionRecord.class).stream()
                    .filter(result -> result.value().executionId().equals(commitment.value().executionId())).count());
            }
        }
    }

    @Test void untimedResponseOpensOnceAtTheCascadeBoundary() {
        var session = mixedNight(DECLARED_PRODUCTIONS);
        SessionTestAccess.beginLaterNight(session, 0);
        session.forceCloseNightSelection();
        var owner = session.players().getFirst();
        var capability = ability(owner, "moonchild_choice");
        var choice = session.choices().acquire(owner.id(), capability, null, capability.definition().targetSpec(),
            DeferredChoiceService.RolePolicy.RETAIN_ACQUIRED, DeferredChoiceService.Checkpoint.CASCADE,
            capability.definition().promptTimeoutPolicy(), java.util.Set.of(), null,
            DeferredChoiceService.OutcomeRelevance.CAN_CHANGE_OUTCOME);
        long duration = session.config().triggeredPromptTimeoutTicks();
        assertInstanceOf(ChoiceInputClose.UntilAnswered.class, choice.timing().inputClose());
        assertFalse(session.choices().visibleTo(owner.id(), choice.id()));
        assertFalse(session.choices().tick(duration + 1));
        assertTrue(session.ledger().facts(DeferredChoiceCommitted.class).isEmpty());

        var cascade = session.resolution().cascade();
        long openedAt = duration + 1;
        session.choices().openCascadeInput(cascade, openedAt);
        assertTrue(session.choices().canAnswer(owner.id(), choice.id(), openedAt));
        assertEquals(Long.MAX_VALUE, choice.input().timeoutTick());
        session.choices().openCascadeInput(cascade, openedAt + 1);
        assertTrue(session.choices().canAnswer(owner.id(), choice.id(), openedAt + duration * 2));
        assertTrue(transitions(session).isEmpty());
    }

    @Test void ordinaryLateChoiceWaitsUntilItsOwnerDisconnects() {
        var session = mixedNight(DECLARED_PRODUCTIONS);
        attack(session);

        var prompt = session.prompts().pending().iterator().next();
        var owner = session.player(prompt.player());
        long later = session.currentTick() + session.config().triggeredPromptTimeoutTicks() * 2;
        session.tick(later);
        assertEquals(Long.MAX_VALUE, prompt.timeoutTick());
        assertTrue(session.prompts().canAnswer(owner.id(), prompt.promptId()));

        int previousKnowledge = owner.knowledge().entries().size();
        owner.setConnected(false);
        advanceUntil(session, () -> owner.knowledge().entries().size() > previousKnowledge);
        assertFalse(session.prompts().hasPending());
        assertEquals(previousKnowledge + 1, owner.knowledge().entries().size());
    }

    @Test void clockAppliesEachSuspensionOnceWithoutChangingItsIdentity() {
        long duration = mixedNight(DECLARED_PRODUCTIONS).config().triggeredPromptTimeoutTicks();
        var id = new ChoiceBoundaryId(UUID.randomUUID());
        var window = new ChoiceResponseWindow(new ChoiceInputClose.WhenOpened(id, duration));
        assertTrue(window.openAt(10));
        assertFalse(window.openAt(11));
        assertTrue(window.synchronize(true, 13));
        assertFalse(window.synchronize(true, 17));
        assertEquals(duration - 3, window.remainingAt(17));
        assertTrue(window.synchronize(false, 18));
        assertFalse(window.synchronize(false, 18));
        assertEquals(new ChoiceInputClose.AtDeadline(id, 15 + duration), window.close());
        assertEquals(duration - 4, window.remainingAt(19));
    }

    @Test void evaluationLocksAnotherChoiceAndAbandonmentCannotResumeIt() {
        int operationsPerTick = 64;
        for (boolean abandon : List.of(false, true)) {
            SystemProperties.with("veiled.resolution.operationsPerTick", Integer.toString(operationsPerTick), () -> {
                var session = mixedNight(LEGACY_PERMISSIVE);
                var ravenkeeper = session.players().get(1);
                var original = ability(ravenkeeper, "ravenkeeper_info");
                var base = original.definition();
                var starts = new AtomicInteger();
                var finishes = new AtomicInteger();
                long duration = session.config().triggeredPromptTimeoutTicks();
                long work = (duration + 5) * operationsPerTick;
                AbilityEffect.Resumable delayed = (context, intent, output) -> {
                    starts.incrementAndGet();
                    var effect = base.effect().begin(context, intent, output);
                    return new ExactWork<>() {
                        private long done;

                        @Override public boolean advance(ResolutionWorkBudget budget) {
                            while (done < work) {
                                if (!budget.trySpend()) return false;
                                done++;
                            }
                            return effect.advance(budget);
                        }

                        @Override public Boolean completedValue() {
                            finishes.incrementAndGet();
                            return effect.completedValue();
                        }
                    };
                };
                PlayerTestAccess.removeAbility(ravenkeeper, original);
                PlayerTestAccess.addAbility(ravenkeeper, session.newAbilityInstance(ravenkeeper, new AbilityDefinition(
                    base.id(), base.nameTranslationKey(), base.descriptionTranslationKey(), base.trigger(), base.input(),
                    base.lifecycle(), delayed, base.availabilityRule(), base.triggerInteraction(), base.promptVisibility(),
                    base.actionVisibility(), base.eventRule(), base.dysfunctionPolicy(), base.concepts())));
                attack(session);

                var prompt = session.prompts().pending().iterator().next();
                var choice = session.choices().pending().getFirst();
                long suspendedAt = session.currentTick();
                session.answerPrompt(ravenkeeper.id(), prompt.promptId(), target(session, 4));
                assertFalse(session.choices().responseClockRunning(choice.id()));
                assertFalse(session.choices().canAnswer(choice.owner(), choice.id(), session.currentTick()));
                assertThrows(GameRuleException.class, () -> session.choices().confirm(choice.owner(), choice.id(), target(session, 3)));
                for (int tick = 1; tick <= duration; tick++) {
                    session.tick(suspendedAt + tick);
                    assertTrue(session.resolution().evaluating());
                    assertEquals(Long.MAX_VALUE, choice.input().timeoutTick());
                }

                if (abandon) {
                    session.resolution().abandonForGameEnd();
                    assertEquals(MatchPhase.NIGHT_RESOLUTION, session.phase());
                    assertFalse(session.resolution().acceptsPromptInput());
                    assertFalse(session.choices().responseClockRunning(choice.id()));
                    assertFalse(session.choices().canAnswer(choice.owner(), choice.id(), session.currentTick()));
                    assertThrows(GameRuleException.class, () -> session.prompts().answer(ravenkeeper.id(), prompt.promptId(), target(session, 4)));
                    assertThrows(GameRuleException.class, () -> session.choices().confirm(choice.owner(), choice.id(), target(session, 3)));
                    assertFalse(session.prompts().tick(session.currentTick() + work));
                    assertFalse(session.choices().tick(session.currentTick() + work));
                    assertTrue(session.ledger().facts(DeferredChoiceCommitted.class).isEmpty());
                    assertEquals(0, finishes.get());
                } else {
                    advanceUntil(session, () -> session.choices().canAnswer(choice.owner(), choice.id(), session.currentTick()));
                    assertEquals(Long.MAX_VALUE, choice.input().timeoutTick());
                    assertEquals(PublicResolutionProgress.PROCESSING, session.resolution().publicProgress());
                    assertEquals(1, finishes.get());
                }
                assertEquals(1, starts.get());
            });
        }
    }

    private static GameSession mixedNight(LethalProductionContract contract) {
        var config = TestSessionFactory.fastConfig();
        config.triggeredPromptTimeoutTicks = 10;
        var roles = new String[] {"moonchild", "ravenkeeper", "shabaloth", "klutz", "chef", "soldier", "slayer"};
        var session = contract == LEGACY_PERMISSIVE
            ? TestSessionFactory.createLegacyConfiguredRoles(0L, config.build(), roles)
            : TestSessionFactory.createConfiguredRoles(config.build(), roles);
        session.players().forEach(player -> assign(session, player, player.role().definition()));
        return session;
    }

    private static void attack(GameSession session) {
        SessionTestAccess.beginLaterNight(session, 0);
        advanceUntil(session, () -> session.resolution().stable());
        var attacker = session.players().get(2);
        session.selectAbility(attacker.id(), ability(attacker, "shabaloth_kill").instanceId(), pair(session, 0, 1));
        session.forceCloseNightSelection();
        advanceUntil(session, () -> session.prompts().hasPending() && !session.choices().pending().isEmpty());
    }

    private static void advanceUntil(GameSession session, BooleanSupplier condition) {
        for (int ticks = 0; ticks < 2_000 && !condition.getAsBoolean(); ticks++) {
            session.tick(session.currentTick() + 1);
            assertNotEquals(ResolutionStatus.FAILED, session.resolution().status(), session.resolution().failure());
        }
        assertTrue(condition.getAsBoolean(), () -> "Fixture stopped in " + session.phase() + " with " + session.resolution().status());
    }

    private static List<ChoiceInputWindowChanged.Transition> transitions(GameSession session) {
        return session.ledger().facts(ChoiceInputWindowChanged.class).stream().map(fact -> fact.value().transition()).toList();
    }
}
