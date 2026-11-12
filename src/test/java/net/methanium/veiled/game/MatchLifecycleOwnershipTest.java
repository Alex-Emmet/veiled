package net.methanium.veiled.game;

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
import net.methanium.veiled.server.HandStateService;

class MatchLifecycleOwnershipTest {
    @Test
    void matchCompletionRetainsPublicDeathsWithoutDisclosingConcealedEventsEarly() {
        GameSession session = TestSessionFactory.createConfiguredRoles("imp", "chef", "soldier", "monk");
        var victim = session.players().stream().filter(player -> player.role().definition().id().equals("imp"))
            .findFirst().orElseThrow();
        session.beginInitialNightForTesting(0);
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
        var result = new net.methanium.veiled.network.PlayerViewService().buildPublic(session, 1).result();
        org.junit.jupiter.api.Assertions.assertNotNull(result);
        assertEquals(announcements, result.publicDeathAnnouncements());
        session.tick(session.currentTick() + session.config().gameEndTicks());
        assertTrue(session.finished());
        assertEquals(announcements, result.publicDeathAnnouncements());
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
        var host = new MatchHost() {
            public net.methanium.veiled.position.RuntimePositionPlan runtimePositions() { return new FakeMatchHost().runtimePositions(); }
            private final FakeMatchHost delegate = new FakeMatchHost();
            public net.methanium.veiled.position.PlayerMovementPort movement() { return delegate.movement(); }
            public long currentTick() { return 0; }
            public String playerName(UUID id) { return id.toString(); }
            public void beginEvening() {}
            public void freezeAtMidnight() {}
            public void beginMorning() {}
            public void initializeParticipant(UUID id, net.methanium.veiled.map.PositionRegion house) {}
            public void prepareReconnectedParticipant(UUID id) {}
            public void enforceRestrictedInventory(UUID id) {}
            public void releaseParticipant(UUID id) {
                int count = attempts.merge(id, 1, Integer::sum);
                if (id.equals(base.players().getFirst().id()) && count == 1) throw new IllegalStateException("retry");
            }
            public String runtimeWorldId() { return delegate.runtimeWorldId(); }
            public MatchPresentation presentation(GameSession session) { return delegate.presentation(session); }
            public MatchViews views(GameSession session) { return delegate.views(session); }
        };
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.player.GamePlayer>();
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
        FakeMatchHost delegate = new FakeMatchHost();
        var host = new MatchHost() {
            public net.methanium.veiled.position.RuntimePositionPlan runtimePositions() { return new FakeMatchHost().runtimePositions(); }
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
            public net.methanium.veiled.position.PlayerMovementPort movement() { return delegate.movement(); }
            public long currentTick() { return 0; }
            public String playerName(UUID id) { return id.toString(); }
            public void beginEvening() {}
            public void freezeAtMidnight() {}
            public void beginMorning() {}
            public void initializeParticipant(UUID id, net.methanium.veiled.map.PositionRegion house) {}
            public void prepareReconnectedParticipant(UUID id) {}
            public void enforceRestrictedInventory(UUID id) {}
            public void releaseParticipant(UUID id) {}
            public String runtimeWorldId() { return delegate.runtimeWorldId(); }
            public MatchPresentation presentation(GameSession session) { return delegate.presentation(session); }
            public MatchViews views(GameSession session) { return views; }
        };
        var players = new java.util.LinkedHashMap<UUID, net.methanium.veiled.game.player.GamePlayer>();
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
        var forbidden = java.util.Set.of(GameSession.class, net.methanium.veiled.map.RuntimeMap.class,
            net.minecraft.server.level.ServerLevel.class, MatchHost.class,
            net.methanium.veiled.server.match.MinecraftMatchHost.class);
        for (var field : DetachedMatchCleanup.class.getDeclaredFields()) {
            assertFalse(forbidden.contains(field.getType()),
                () -> "Detached cleanup directly retains " + field.getType());
        }
    }
}
