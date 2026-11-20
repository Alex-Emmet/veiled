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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.HashMap;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.game.mechanics.meeting.HandStateService;

class MatchLifecycleOwnershipTest {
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
    void gameEndExpiresWithoutShuttingDownSession() {
        GameSession session = TestSessionFactory.create(1);
        session.beginGameEnd();
        assertFalse(session.finished());

        session.tick(session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(1, session.players().size());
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

        assertThrows(IllegalStateException.class, session::shutdown);
        assertFalse(session.readyForWorldRelease());
        session.shutdown();
        assertTrue(session.readyForWorldRelease());
        assertEquals(2, attempts.get(base.players().getFirst().id()));
        assertEquals(1, attempts.get(base.players().get(1).id()));
        session.detachedShutdownCleanup().start().join();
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
    void failedArtifactWriteRetriesWithoutSession(@TempDir Path directory) {
        GameSession base = TestSessionFactory.create(1);
        var player = base.players().getFirst();
        var store = new FailOnceAuditStore(directory);
        GameSession session = new GameSession(base.matchId(), new FakeMatchHost(), base.config(),
            base.rosterConfiguration(), base.map(), Map.of(player.id(), player), base.roster(),
            17L, new HandStateService(), store, ContentCatalog.fromRegistries());

        assertTrue(session.attemptShutdown().worldReleaseReady());
        DetachedMatchCleanup detached = session.detachedShutdownCleanup();
        detached.start().join();
        assertTrue(detached.poll() != null);
        assertFalse(detached.complete());
        assertEquals(java.util.List.of("audit"), detached.pendingSteps());
        detached.start().join();
        assertEquals(null, detached.poll());
        assertTrue(detached.complete());
        assertEquals(2, store.attempts);
        assertTrue(Files.exists(directory.resolve(session.matchId() + "-17.jsonl")));
    }

    private static final class FailOnceAuditStore extends MatchAuditStore {
        private int attempts;

        FailOnceAuditStore(Path directory) { super(directory); }

        @Override
        public PreparedWrite prepare(MatchId matchId, long seed, net.methanium.veiled.debug.MatchAuditLog log) {
            var write = super.prepare(matchId, seed, log);
            return () -> {
                if (++attempts == 1) throw new java.io.IOException("synthetic audit failure");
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
