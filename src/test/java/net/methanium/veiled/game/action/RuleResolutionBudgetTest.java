package net.methanium.veiled.game.action;

import static net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.postLethalEvent;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityDefinition;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityEffect;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.ability.policy.ActionWindow;
import net.methanium.veiled.game.mechanics.ability.policy.ConsumptionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming;
import net.methanium.veiled.game.mechanics.ability.policy.OwnerLifePolicy;
import net.methanium.veiled.game.mechanics.ability.policy.PendingActionDeathPolicy;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionTiming;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.ability.target.TargetRules;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.*;

class RuleResolutionBudgetTest {

    @Test
    void finiteCascadeHasIdenticalOrderingAcrossBudgets() {
        assertEquals(runFinite(100_000), runFinite(1));
    }

    private List<String> runFinite(long budget) {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var calls = new ArrayList<String>();
        for (var player : session.playersBySeat()) {
            for (String id : List.of("b", "a")) {
                var definition = postLethalEvent(id, AbilityTrigger.ON_ABILITY_RESOLVED, (context, intent, output) -> {
                    calls.add(context.player(intent.actorId()).seatIndex() + ":" + id);
                    return true;
                });
                player.abilities().add(new AbilityInstance(definition));
            }
        }
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(budget, 100_000, 1_000));
        var owner = session.players().getFirst();
        coordinator.enqueueBatch(List.of(new GameEvent.AbilityResolved(owner.id(), java.util.UUID.randomUUID(), "seed", List.of())));
        int ticks = 0;
        do { coordinator.pumpForTick(ticks++); } while (!coordinator.stable() && ticks < 10_000);
        assertTrue(coordinator.stable(), coordinator.failure());
        assertEquals(6, calls.size());
        assertEquals(List.of("0:a", "0:b", "1:a", "1:b", "2:a", "2:b"), calls);
        assertEquals(0, session.prompts().pending().size());
        coordinator.pumpForTick(ticks);
        assertEquals(6, calls.size());
        return calls;
    }

    @Test
    void cycleFailsAtTotalLimitAndCannotResume() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var owner = session.players().getFirst();
        var calls = new AtomicInteger();
        var base = postLethalEvent("cycle", AbilityTrigger.ON_ABILITY_RESOLVED, (context, intent, output) -> {
            calls.incrementAndGet();
            return true;
        });
        var ability = new AbilityInstance(new AbilityDefinition(base.id(), base.nameTranslationKey(), base.descriptionTranslationKey(),
            base.trigger(), base.actionWindow(), base.resolutionTiming(), base.resolutionStep(), base.deliveryTiming(),
            ConsumptionTiming.ON_SUCCESS, base.resetPolicy(), base.ownerLifePolicy(), base.pendingDeathPolicy(),
            -1, base.targetRule(), base.effect()));
        owner.abilities().add(ability);
        var coordinator = new RuleResolutionCoordinator(session, new ResolutionLimits(2, 8, 100));
        coordinator.enqueueBatch(List.of(new GameEvent.AbilityResolved(owner.id(), ability.instanceId(), "seed", List.of())));
        for (int tick = 0; tick < 20; tick++) coordinator.pumpForTick(tick);
        assertEquals(ResolutionStatus.FAILED, coordinator.status());
        assertFalse(coordinator.stable());
        assertEquals(8, calls.get());
        assertTrue(coordinator.failure().contains("cycle"));
        assertEquals(1, session.auditEntries().stream().filter(entry -> entry.type().equals("resolution_failed")).count());
    }

    @Test
    void deferredSessionDoesNotAdvanceAnExpiredPhaseAndDoesNotReplenishItsTickBudget() {
        String key = "veiled.resolution.candidatesPerTick";
        String previous = System.getProperty(key);
        try {
            System.setProperty(key, "1");
            var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
            SessionTestAccess.beginFreeDay(session, 0);
            var calls = new AtomicInteger();
            for (var player : session.players()) {
                player.abilities().add(new AbilityInstance(postLethalEvent("morning", AbilityTrigger.ON_MORNING,
                    (context, intent, output) -> { calls.incrementAndGet(); return true; })));
            }
            session.resolveEvent(new GameEvent.MorningStarted(0));
            assertEquals(ResolutionStatus.DEFERRED, session.resolution().status());
            assertEquals(1, calls.get());
            session.resolution().pump();
            assertEquals(1, calls.get());
            session.tick(1);
            assertEquals(2, calls.get());
            assertEquals(MatchPhase.FREE_DAY, session.phase());
            assertTrue(session.phaseDeadlineExpired());
            for (long tick = 2; tick < 100 && !session.resolution().stable(); tick++) session.tick(tick);
            assertEquals(3, calls.get());
            assertTrue(session.resolution().stable());
            assertNotEquals(MatchPhase.FREE_DAY, session.phase());
        } finally {
            if (previous == null) System.clearProperty(key);
            else System.setProperty(key, previous);
        }
    }
}
