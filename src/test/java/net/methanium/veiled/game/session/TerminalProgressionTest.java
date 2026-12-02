package net.methanium.veiled.game.session;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;

class TerminalProgressionTest {
    @Test
    void deadlineIgnoresFailedResolution() throws Exception {
        var session = TestSessionFactory.create(1);
        var status = session.resolution().getClass().getDeclaredField("status");
        status.setAccessible(true);
        var failure = session.resolution().getClass().getDeclaredField("failure");
        failure.setAccessible(true);
        status.set(session.resolution(), ResolutionStatus.FAILED);
        failure.set(session.resolution(), "Injected resolution failure");
        session.beginGameEnd();
        assertTrue(session.auditEntries().stream().anyMatch(entry -> entry.type().equals("terminal_resolution_discarded")));
        assertNull(session.resolution().failure());
        status.set(session.resolution(), ResolutionStatus.FAILED);
        session.tick(session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(ResolutionStatus.FAILED, session.resolution().status());
    }

    @Test
    void terminalTransitionDiscardsQueuedEffectsAndRejectsNewDispatch() {
        var session = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var calls = new AtomicInteger();
        var actor = session.players().getFirst();
        var ability = new AbilityInstance(net.methanium.veiled.game.fixtures.RoleAbilityTestSupport.postLethalEvent(
            "terminal_probe", AbilityTrigger.ON_MORNING, (context, intent, output) -> { calls.incrementAndGet(); return true; }));
        PlayerTestAccess.addAbility(actor, ability);
        var prompt = new net.methanium.veiled.game.mechanics.prompt.PendingAbilityPrompt(java.util.UUID.randomUUID(), actor.id(),
            ability.instanceId(), new GameEvent.MorningStarted(0), net.methanium.veiled.game.mechanics.ability.target.TargetSpec.none(),
            net.methanium.veiled.game.mechanics.ability.policy.PromptVisibility.PRIVATE, Long.MAX_VALUE);
        session.prompts().openBatch(List.of(prompt));
        assertTrue(session.prompts().hasPending());
        session.resolution().enqueueBatch(List.of(new GameEvent.MorningStarted(0)));
        session.beginGameEnd();
        session.resolution().enqueueBatch(List.of(new GameEvent.MorningStarted(1)));
        session.resolution().completePromptLayer(List.of());
        session.prompts().openBatch(List.of(prompt));
        session.resolution().pumpForTick(100);
        session.tick(session.currentTick() + session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(0, calls.get());
        assertEquals(0, session.resolution().pendingBatches());
        assertFalse(session.prompts().hasPending());
        assertFalse(session.execution().hasPending());
    }

    @Test
    void victoryFromStableCallbackDoesNotResumeDispatch() {
        var session = TestSessionFactory.createConfiguredRoles("soldier", "monk", "saint");
        SessionTestAccess.beginFreeDay(session, 0);
        session.resolveEvent(new GameEvent.MorningStarted(0));
        assertEquals(MatchPhase.GAME_END, session.phase());
        assertNotNull(session.outcome());
        session.resolution().enqueueBatch(List.of(new GameEvent.MorningStarted(1)));
        session.resolution().pump();
        assertEquals(0, session.resolution().pendingBatches());
        session.tick(session.currentTick() + session.phaseTicksRemaining());
        assertTrue(session.finished());
    }

    @Test
    void terminalTickDoesNotInvokeFailingItemOrNavigationAdapters() {
        var base = TestSessionFactory.createConfiguredRoles("imp", "monk", "saint");
        var delegate = new FakeMatchHost();
        var calls = new AtomicInteger();
        var host = (MatchHost) java.lang.reflect.Proxy.newProxyInstance(MatchHost.class.getClassLoader(),
            new Class<?>[] {MatchHost.class}, (proxy, method, arguments) -> {
                if (List.of("deliverExposureCompletions", "tickMatchAdapters", "synchronizeTransformedItems").contains(method.getName())) {
                    calls.incrementAndGet();
                    throw new IllegalStateException("Injected adapter failure");
                }
                return method.invoke(delegate, arguments);
            });
        var players = new java.util.LinkedHashMap<java.util.UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        var session = new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(), base.map(), players,
            base.roster(), 1L, new net.methanium.veiled.game.mechanics.meeting.HandStateService(),
            new net.methanium.veiled.debug.InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
        assertThrows(IllegalStateException.class, () -> session.tick(0));
        assertEquals(1, calls.get());
        session.beginGameEnd();
        session.tick(session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(1, calls.get());
    }
}
