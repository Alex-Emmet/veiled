package net.methanium.veiled.game.session;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.DetachedMatchCleanup;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.contract.MatchViews;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.session.state.ShutdownProgress;
import net.methanium.veiled.game.fixtures.DelegatingMatchHost;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;
import net.methanium.veiled.game.mechanics.resolution.ResolutionObserver;
import net.methanium.veiled.game.participant.admin.AdminActor;
import net.methanium.veiled.game.session.ending.MatchEndPreparation;
import net.methanium.veiled.game.session.ending.MatchEndPresentation;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.action.ActionExecutionId;
import net.methanium.veiled.game.history.action.ChoiceInputOrigin;
import net.methanium.veiled.game.history.action.DeferredChoiceCommitted;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.choice.ChoiceEffectDue;
import net.methanium.veiled.game.mechanics.prompt.PromptAnswer;

class MatchLifecycleOwnershipTest {
    @Test
    void publicChoiceRetryReturnsTheCommittedFactAfterCaptureFails() {
        var ledger = new MatchLedger();
        var actor = UUID.randomUUID();
        var target = new AbilityTarget.PlayerTarget(UUID.randomUUID());
        var selected = new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 42);
        var terminal = new FactContext(1, MatchPhase.GAME_END, 60);
        var commitment = ledger.recordFact(selected, new DeferredChoiceCommitted(UUID.randomUUID(), actor,
            UUID.randomUUID(), "moonchild_choice", new PromptAnswer.Target(target), ChoiceInputOrigin.PLAYER,
            null, ActionExecutionId.create(), selected, new ChoiceEffectDue.OnAcceptance()));
        var record = new PublicActionRecord(selected.round(), selected.tick(), actor, "moonchild_choice", target);
        var rejected = new IllegalStateException("Capture unavailable");

        try (var ignored = ledger.captureFacts(id -> { throw rejected; })) {
            assertSame(rejected, assertThrows(IllegalStateException.class,
                () -> ledger.publicChoiceActionOnce(commitment.id(), terminal, record)));
            assertSame(ledger.timeline().getLast(), ledger.publicChoiceActionOnce(commitment.id(), terminal, record));
        }

        assertEquals(List.of(record), ledger.publicActions());
        assertEquals(2, ledger.timeline().size());
        var conflicting = new PublicActionRecord(selected.round(), selected.tick(), actor, "moonchild_choice",
            new AbilityTarget.PlayerTarget(UUID.randomUUID()));
        assertThrows(IllegalStateException.class, () -> ledger.publicChoiceActionOnce(commitment.id(), terminal, conflicting));
    }

    @Test
    void preparingActivationDefersInitialNightAndDirectParticipantActionsUntilCommit() {
        var host = new net.methanium.veiled.game.fixtures.EngineTestHost();
        host.tick = 100;
        var session = copySession(TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk"), host);
        session.prepareRules();
        session.players().forEach(player -> session.initializeParticipant(player.id()));
        session.prepareActivation();
        assertEquals(MatchPhase.STARTING, session.phase());
        var participant = session.players().getFirst().id();
        assertFalse(session.participantInputsCommitted());
        assertFalse(session.playerActions().shopMutationsAllowed(participant, true));

        host.tick = 10_000;
        session.tick(host.tick);
        assertEquals(0, session.currentTick());
        assertEquals(MatchPhase.STARTING, session.phase());
        var denied = assertThrows(net.methanium.veiled.game.session.error.GameRuleException.class, session::requirePlayerInputs);
        assertEquals("MATCH_STARTING", denied.code());

        session.requireActivationCommit();
        session.commitActivation(host.tick);
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertTrue(session.participantInputsCommitted());
        session.requirePlayerInputs();
        assertEquals(10_000, session.currentTick());
        session.tick(++host.tick);
        assertEquals(10_001, session.currentTick());
    }

    @Test
    void matchCompletionRetainsPublicDeathsWithoutDisclosingConcealedEventsEarly() {
        GameSession session = TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk");
        var victim = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        SessionTestAccess.beginInitialNight(session, 0);
        assertTrue(session.executePlayerRecord(victim.id()).died());
        assertTrue(session.publicDeathAnnouncements().isEmpty());

        assertTrue(session.checkWinConditions());
        session.beginGameEnd();
        var announcements = session.publicDeathAnnouncements();
        assertEquals(1, announcements.size());
        assertEquals("splash.veiled.public_death.single", announcements.getFirst().titleTranslationKey());
        assertEquals(session.playerName(victim.id()), announcements.getFirst().argument());
        session.announceDeaths();
        assertEquals(announcements, session.publicDeathAnnouncements());
        session.checkWinConditions();
        var projection = new net.methanium.veiled.network.projection.gameplay.PlayerViewService();
        var live = projection.buildPublic(session, 1, false).result();
        org.junit.jupiter.api.Assertions.assertNotNull(live);
        assertTrue(live.publicDeathAnnouncements().isEmpty());
        var terminalHistory = net.methanium.veiled.network.projection.gameplay.PlayerViewService.finalPublicHistory(session);
        assertEquals(announcements, terminalHistory.deathAnnouncements());
        session.tick(session.currentTick() + session.phaseTicksRemaining());
        assertTrue(session.finished());
        assertEquals(announcements, terminalHistory.deathAnnouncements());
    }

    @Test
    void repeatedDeathsUnderTheSameNameGetConsecutivePublicIdentities() {
        var session = TestSessionFactory.createConfiguredRoles("chef", "soldier", "monk", "imp");
        var victim = session.players().getFirst().id();
        var other = session.players().get(1).id();
        SessionTestAccess.beginLaterNight(session, 0);
        session.deaths().resolve(other, net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);
        session.life().revive(other);
        session.onResolutionStable();
        assertTrue(session.publicDeathAnnouncements().isEmpty());

        session.deaths().resolve(victim, net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);
        session.announceDeaths();
        session.life().revive(victim);
        session.deaths().resolve(victim, net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);
        session.announceDeaths();
        session.announceDeaths();

        var announcements = session.publicDeathAnnouncements();
        assertEquals(2, announcements.size());
        assertEquals(0L, announcements.getFirst().sequence());
        assertEquals(1L, announcements.getLast().sequence());
        assertEquals(java.util.List.of(victim), announcements.getFirst().players());
        assertEquals(java.util.List.of(victim), announcements.getLast().players());
        assertEquals(announcements.getFirst().argument(), announcements.getLast().argument());
    }

    @Test
    void failedTerminalDeathNoticeStillSealsOneAnnouncementInSeatOrder() {
        var base = TestSessionFactory.createConfiguredRoles("chef", "soldier", "monk", "imp");
        var attempts = new java.util.ArrayList<MatchNotice>();
        var host = new net.methanium.veiled.game.fixtures.EngineTestHost() {
            @Override public String playerName(UUID player) { return "Same name"; }
            @Override public MatchPresentation presentation(GameSession session) {
                var delegate = super.presentation(session);
                return (MatchPresentation) java.lang.reflect.Proxy.newProxyInstance(
                    MatchPresentation.class.getClassLoader(), new Class<?>[] {MatchPresentation.class}, (proxy, method, args) -> {
                        if (method.getName().equals("noticeAll") && args[0] instanceof MatchNotice notice
                                && notice.kind() == MatchNotice.Kind.LIFE_EVENT) {
                            attempts.add(notice);
                            if (attempts.size() == 1) throw new IllegalStateException("Synthetic presentation failure");
                        }
                        return method.invoke(delegate, args);
                    });
            }
        };
        var session = copySession(base, host);
        var seats = session.playersBySeat().stream().map(player -> player.id()).toList();
        SessionTestAccess.beginLaterNight(session, 0);
        session.deaths().resolve(seats.get(1), net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);
        session.deaths().resolve(seats.getFirst(), net.methanium.veiled.game.mechanics.death.model.DeathCause.NIGHT_KILL);

        session.beginGameEnd();
        assertEquals(MatchPhase.GAME_END, session.phase());
        assertTrue(session.historySealed());
        var retained = session.publicDeathAnnouncements();
        assertEquals(1, retained.size());
        assertEquals(seats.subList(0, 2), retained.getFirst().players());
        assertEquals("Same name, Same name", retained.getFirst().argument());
        session.advanceTerminalPreparation(1);
        session.advanceTerminalPreparation(2);

        assertEquals(retained, session.publicDeathAnnouncements());
        assertEquals(1, attempts.size());
        assertEquals(retained, session.historySnapshot().publicHistory().deathAnnouncements());
    }

    @Test
    void gameEndExpiresWithoutShuttingDownSession() {
        GameSession session = TestSessionFactory.create(1);
        session.beginGameEnd();
        assertFalse(session.finished());

        session.tick(session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(1, session.players().size());
    }

    @Test
    void playbackWaitsForTheFirstPlanEvenAfterTheFormerDeadline() {
        var plan = new java.util.concurrent.atomic.AtomicReference<MatchEndPresentation>();
        var captures = new java.util.concurrent.atomic.AtomicInteger();
        var session = winningSession(delegate -> (proxy, method, args) -> {
            if (method.getName().equals("startMatchEndPreparation")) captures.incrementAndGet();
            if (method.getName().equals("pollMatchEndPreparation")) {
                return plan.get() == null ? new MatchEndPreparation.Pending() : new MatchEndPreparation.Ready(plan.get());
            }
            return method.invoke(delegate, args);
        });
        session.beginGameEnd();
        var frozen = session.historySnapshot();
        long installationTick = session.currentTick() + session.config().gameEndTicks() + 1;

        session.tick(installationTick - 1);

        assertFalse(session.finished());
        assertEquals(-1, session.phaseTicksRemaining());
        org.junit.jupiter.api.Assertions.assertNull(session.matchEnd().plan());
        org.junit.jupiter.api.Assertions.assertSame(frozen, session.historySnapshot());
        plan.set(new MatchEndPresentation("a".repeat(64), 2, true));
        session.tick(installationTick);

        assertEquals(1, captures.get());
        assertEquals(plan.get(), session.matchEnd().plan());
        assertEquals(installationTick, session.matchEnd().startedTick());
        assertEquals(session.matchEnd().schedule().durationTicks(), session.phaseTicksRemaining());
    }

    @Test
    void terminalOutputRetriesEachUnacknowledgedStageWithOneCapture() {
        var attempts = new ArrayList<String>();
        var arguments = new ArrayList<Object>();
        var session = winningSession(delegate -> (proxy, method, args) -> {
            switch (method.getName()) {
                case "finalHistoryAvailable" -> { return true; }
                case "sealHistory", "prepareFinalHistory", "startMatchEndPreparation" -> {
                    if (args != null) arguments.add(args[0]);
                    boolean firstAttempt = !attempts.contains(method.getName());
                    attempts.add(method.getName());
                    if (firstAttempt) throw new IllegalStateException(method.getName());
                }
                default -> {}
            }
            return method.invoke(delegate, args);
        });

        assertThrows(IllegalStateException.class, session::beginGameEnd);
        var frozen = session.historySnapshot();
        assertFalse(session.historySealed());
        assertThrows(IllegalStateException.class, () -> session.advanceTerminalPreparation(1));
        assertTrue(session.historySealed());
        assertThrows(IllegalStateException.class, () -> session.advanceTerminalPreparation(2));
        session.advanceTerminalPreparation(3);
        session.advanceTerminalPreparation(4);
        assertEquals(List.of("sealHistory", "sealHistory", "prepareFinalHistory", "prepareFinalHistory",
            "startMatchEndPreparation", "startMatchEndPreparation"), attempts);
        assertEquals(4, arguments.size());
        arguments.forEach(argument -> assertSame(frozen, argument));
        assertSame(frozen, session.historySnapshot());
    }

    @Test
    void terminationStillRetriesUnacceptedHistoryAndSuppressesLivePreparation() {
        var attempts = new ArrayList<Object>();
        var session = winningSession(delegate -> (proxy, method, args) -> {
            if (method.getName().equals("startMatchEndPreparation"))
                throw new AssertionError("Terminating matches do not start playback");
            if (method.getName().equals("sealHistory")) {
                attempts.add(args[0]);
                if (attempts.size() == 1) throw new IllegalStateException("presentation unavailable");
            }
            return method.invoke(delegate, args);
        });
        assertThrows(IllegalStateException.class, session::beginGameEnd);

        assertTrue(session.prepareRelease(1, () -> true));
        assertEquals(List.of(session.historySnapshot(), session.historySnapshot()), attempts);
        assertTrue(session.historySealed());
        assertTrue(session.attemptShutdown().worldReleaseReady());
    }

    private static GameSession winningSession(
            java.util.function.Function<MatchPresentation, java.lang.reflect.InvocationHandler> wrap) {
        var base = TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk");
        var host = new net.methanium.veiled.game.fixtures.EngineTestHost() {
            @Override public MatchPresentation presentation(GameSession session) {
                return proxyPresentation(wrap.apply(super.presentation(session)));
            }
        };
        var session = copySession(base, host);
        reachWinningOutcome(session);
        return session;
    }

    private static void reachWinningOutcome(GameSession session) {
        SessionTestAccess.beginInitialNight(session, 0);
        assertTrue(session.executePlayerRecord(session.players().getFirst().id()).died());
        assertTrue(session.checkWinConditions());
    }

    @Test
    void phaseExitAbandonsARequestWhenSettlementEntersGameEndWithoutAnOutcome() {
        assertAbandonedPhaseExit(true);
    }

    @Test
    void phaseExitAbandonsARequestWhenSettlementReplacesTheSameNamedPhase() {
        assertAbandonedPhaseExit(false);
    }

    private static void assertAbandonedPhaseExit(boolean terminal) {
        var base = TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk");
        var callback = new AtomicReference<Runnable>();
        var host = new net.methanium.veiled.game.fixtures.EngineTestHost() {
            @Override public ResolutionObserver resolutionObserver(UUID match) {
                return new ResolutionObserver() {
                    @Override public void observed(Observation observation) {
                        var action = callback.getAndSet(null);
                        if (action != null) action.run();
                    }
                };
            }
        };
        var session = copySession(base, host);
        SessionTestAccess.beginFreeDay(session, 0);
        callback.set(terminal ? session::beginGameEnd : () -> SessionTestAccess.beginFreeDay(session, 0));
        session.skipPhase(new AdminActor(null, "test"));

        assertNull(callback.get());
        assertNull(session.outcome());
        assertEquals(terminal ? MatchPhase.GAME_END : MatchPhase.FREE_DAY, session.phase());
        assertFalse(session.ledger().factValues(net.methanium.veiled.game.history.PhaseTransitionRecord.class)
            .stream().anyMatch(transition -> transition.next() == MatchPhase.MEETING));
    }

    private static GameSession copySession(GameSession base, MatchHost host) {
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        return new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(), base.map(),
            players, base.roster(), 0, new HandStateService(), new net.methanium.veiled.debug.InMemoryMatchAuditStore(), base.content());
    }

    private static MatchPresentation proxyPresentation(java.lang.reflect.InvocationHandler handler) {
        return (MatchPresentation) java.lang.reflect.Proxy.newProxyInstance(
            MatchPresentation.class.getClassLoader(), new Class<?>[] {MatchPresentation.class}, handler);
    }

    @Test
    void shutdownBeforeStartupIsIdempotent(@TempDir Path directory) {
        GameSession base = TestSessionFactory.create(1);
        var player = base.players().getFirst();
        GameSession session = new GameSession(base.matchId(), new FakeMatchHost(),
            base.config(), base.rosterConfiguration(), base.map(),
            Map.of(player.id(), player), base.roster(), 17L, new HandStateService(),
            new MatchAuditStore(directory), ContentCatalog.fromRegistries());

        session.shutdown();
        session.shutdown();
        session.detachedShutdownCleanup().start().join();

        assertTrue(Files.exists(directory.resolve(session.matchId() + "-17.jsonl")));
        assertTrue(session.readyForWorldRelease());
    }

    @Test
    void shutdownRetriesFailedParticipantRelease(@TempDir Path directory) {
        GameSession base = TestSessionFactory.create(2);
        var attempts = new HashMap<UUID, Integer>();
        var host = new DelegatingMatchHost() {
            public void releaseParticipant(UUID id) {
                int count = attempts.merge(id, 1, Integer::sum);
                if (id.equals(base.players().getFirst().id()) && count == 1) throw new IllegalStateException("retry");
            }
        };
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        GameSession session = new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(),
            base.map(), players, base.roster(), 17L, new HandStateService(),
            new MatchAuditStore(directory), ContentCatalog.fromRegistries());

        var firstPass = session.attemptShutdown(() -> false);
        assertFalse(firstPass.worldReleaseReady());
        org.junit.jupiter.api.Assertions.assertNull(firstPass.worldFailure());
        assertTrue(attempts.isEmpty());

        var allowance = new java.util.concurrent.atomic.AtomicInteger(1);
        var failed = session.attemptShutdown(() -> allowance.getAndDecrement() > 0);
        org.junit.jupiter.api.Assertions.assertNotNull(failed.worldFailure());
        assertFalse(session.readyForWorldRelease());
        allowance.set(1);
        var next = session.attemptShutdown(() -> allowance.getAndDecrement() > 0);
        assertFalse(next.worldReleaseReady());
        assertEquals(1, attempts.get(base.players().get(1).id()));
        session.shutdown();
        assertTrue(session.readyForWorldRelease());
        assertEquals(2, attempts.get(base.players().getFirst().id()));
        assertEquals(1, attempts.get(base.players().get(1).id()));
        session.detachedShutdownCleanup().start().join();
    }

    @Test
    void persistentTerminalViewFailureDoesNotPreventWorldRelease() {
        var attempts = new java.util.concurrent.atomic.AtomicInteger();
        var host = new net.methanium.veiled.game.fixtures.EngineTestHost() {
            @Override public MatchViews views(GameSession session) {
                return new MatchViews() {
                    public void publish(UUID id) {}
                    public void publishAll() {
                        if (session.phase() != MatchPhase.GAME_END) return;
                        attempts.incrementAndGet();
                        throw new IllegalStateException("Terminal view send failed");
                    }
                    public void sessionEnded(UUID id) {}
                };
            }
        };
        var session = copySession(TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk"), host);
        reachWinningOutcome(session);

        assertTrue(session.prepareRelease(1, () -> true));
        assertTrue(session.historySealed());
        assertTrue(attempts.get() > 0);
        assertTrue(session.attemptShutdown().worldReleaseReady());

        int terminalAttempts = attempts.get();
        session.views().publishAll();
        session.views().retryPendingPublications();
        assertEquals(terminalAttempts, attempts.get());
    }

    @Test
    void sessionEndedViewFailureDoesNotPreventWorldRelease(@TempDir Path directory) {
        GameSession base = TestSessionFactory.create(1);
        var player = base.players().getFirst();
        var host = new DelegatingMatchHost() {
            private final MatchViews views = new MatchViews() {
                private boolean failed;
                public void publish(UUID id) {}
                public void publishAll() {}
                public void sessionEnded(UUID id) {
                    if (!failed) {
                        failed = true;
                        throw new IllegalStateException("synthetic view failure");
                    }
                }
            };
            public MatchViews views(GameSession session) { return views; }
        };
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        players.put(player.id(), player);
        GameSession session = new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(), base.map(),
            players, base.roster(), 17L, new HandStateService(), new MatchAuditStore(directory),
            ContentCatalog.fromRegistries());

        ShutdownProgress progress = session.attemptShutdown();

        assertTrue(progress.worldReleaseReady());
        assertTrue(progress.ancillaryComplete());
        assertTrue(progress.worldFailure() != null);
        assertEquals(null, progress.ancillaryFailure());
        assertTrue(session.pendingAncillaryShutdownSteps().stream()
            .anyMatch(step -> step.startsWith("session-ended-views:")));
        assertTrue(session.detachedShutdownCleanup() != null);
        assertTrue(session.attemptShutdown().worldReleaseReady());
    }

    @Test
    void failedArtifactWriteRetriesWhileDrainingWithoutSession(@TempDir Path directory) throws Exception {
        GameSession base = TestSessionFactory.create(1);
        var player = base.players().getFirst();
        var store = new FailTwiceAuditStore(directory);
        GameSession session = new GameSession(base.matchId(), new FakeMatchHost(), base.config(),
            base.rosterConfiguration(), base.map(), Map.of(player.id(), player), base.roster(),
            17L, new HandStateService(), store, ContentCatalog.fromRegistries());

        assertTrue(session.attemptShutdown().worldReleaseReady());
        DetachedMatchCleanup detached = session.detachedShutdownCleanup();
        detached.start().join();
        assertTrue(detached.poll() != null);
        assertFalse(detached.complete());
        assertEquals(java.util.List.of("audit"), detached.pendingSteps());
        detached.drain().get(5, java.util.concurrent.TimeUnit.SECONDS);
        assertNull(detached.poll());
        assertTrue(detached.complete());
        assertEquals(3, store.attempts);
        assertTrue(Files.exists(directory.resolve(session.matchId() + "-17.jsonl")));
    }

    private static final class FailTwiceAuditStore extends MatchAuditStore {
        private int attempts;

        FailTwiceAuditStore(Path directory) { super(directory); }

        @Override
        public PreparedWrite prepare(MatchId matchId, long seed, net.methanium.veiled.debug.MatchAuditLog log) {
            var write = super.prepare(matchId, seed, log);
            return () -> {
                if (++attempts <= 2) throw new java.io.IOException("synthetic audit failure");
                write.save();
            };
        }
    }

    @Test
    void detachedCleanupContainsNoRuntimeOwnershipTypes() {
        var forbidden = java.util.Set.of(GameSession.class, net.methanium.veiled.map.runtime.RuntimeMap.class,
            net.minecraft.server.level.ServerLevel.class, MatchHost.class,
            net.methanium.veiled.server.match.MinecraftMatchHost.class);
        for (var field : DetachedMatchCleanup.class.getDeclaredFields()) {
            assertFalse(forbidden.contains(field.getType()),
                () -> "Detached cleanup directly retains " + field.getType());
        }
    }
}
