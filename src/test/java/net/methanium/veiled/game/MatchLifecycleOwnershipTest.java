package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import net.methanium.veiled.debug.MatchAuditStore;
import net.methanium.veiled.map.ExistingLevelWorldManager;
import net.methanium.veiled.server.HandStateService;
import net.methanium.veiled.server.match.MinecraftMatchHost;

class MatchLifecycleOwnershipTest {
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
        GameSession session = new GameSession(new MinecraftMatchHost(null, base.map(), new ExistingLevelWorldManager(null)),
            base.config(), base.publicPreset(), base.map(),
            Map.of(player.id(), player), base.roster(), 17L, new HandStateService(),
            new MatchAuditStore(directory));

        session.shutdown();
        session.shutdown();

        assertTrue(Files.exists(directory.resolve("17.jsonl")));
    }
}
