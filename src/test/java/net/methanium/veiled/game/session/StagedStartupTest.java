package net.methanium.veiled.game.session;

import net.methanium.veiled.game.mechanics.meeting.HandStateService;

import net.methanium.veiled.game.content.*;
import net.methanium.veiled.game.session.contract.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.FakeMatchHost;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import net.methanium.veiled.server.match.*;

import java.lang.reflect.Proxy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class StagedStartupTest {
    @Test void preparedSessionCannotTickAndInitialNightClockBeginsAtActivation() {
        var base = TestSessionFactory.createConfiguredRoles("monk", "imp", "saint");
        var clock = new AtomicLong(100);
        var delegate = new FakeMatchHost();
        var host = (MatchHost) Proxy.newProxyInstance(MatchHost.class.getClassLoader(), new Class<?>[] {MatchHost.class},
            (proxy, method, arguments) -> method.getName().equals("currentTick") ? clock.get() : method.invoke(delegate, arguments));
        var players = new LinkedHashMap<UUID, net.methanium.veiled.game.participant.player.GamePlayer>();
        base.players().forEach(player -> players.put(player.id(), player));
        var session = new GameSession(base.matchId(), host, base.config(), base.rosterConfiguration(), base.map(), players,
            base.roster(), base.seed(), new net.methanium.veiled.game.mechanics.meeting.HandStateService(),
            new net.methanium.veiled.debug.InMemoryMatchAuditStore(), ContentCatalog.fromRegistries());
        session.prepareRules();
        Map<UUID, String> assigned = new LinkedHashMap<>();
        session.players().forEach(player -> assigned.put(player.id(), player.role().startingDefinition().id()));
        assertEquals(MatchPhase.STARTING, session.phase());
        clock.set(10_000); session.tick(10_000);
        assertEquals(MatchPhase.STARTING, session.phase());
        assertNotEquals(10_000, session.currentTick());
        var first = session.players().getFirst();
        session.initializeParticipant(first.id());
        assertThrows(IllegalStateException.class, session::activate);
        for (var player : session.players()) if (!player.id().equals(first.id())) session.initializeParticipant(player.id());
        session.activate();
        assertEquals(10_000, session.currentTick());
        assertEquals(MatchPhase.NIGHT_SELECTION, session.phase());
        assertFalse(session.phaseDeadlineExpired());
        session.players().forEach(player -> assertEquals(assigned.get(player.id()), player.role().startingDefinition().id()));
        assertThrows(IllegalStateException.class, session::activate);
        session.shutdown();
        assertTrue(session.readyForWorldRelease());
    }
}
