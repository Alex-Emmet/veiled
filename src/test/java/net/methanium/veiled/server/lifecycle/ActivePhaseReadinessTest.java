package net.methanium.veiled.server.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.game.session.contract.PhasePreparationRequest;
import net.methanium.veiled.game.session.state.MatchId;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTimeouts.ActivePhaseClientStallPolicy;
import org.junit.jupiter.api.Test;

class ActivePhaseReadinessTest {
    private final AtomicLong now = new AtomicLong();
    private final UUID player = UUID.randomUUID();
    private final Object first = new Object();
    private final Object replacement = new Object();
    private final ActivePhaseReadiness readiness = readiness(ActivePhaseClientStallPolicy.MANUAL);

    private ActivePhaseReadiness readiness(ActivePhaseClientStallPolicy policy) {
        return new ActivePhaseReadiness(
            new PhasePreparationRequest(MatchId.create(), MatchPhase.RETURN_HOME, 2, MatchPhase.NIGHT_SELECTION, 3),
            () -> TimeUnit.MILLISECONDS.toNanos(now.get()), 50, 100, policy);
    }

    @Test void serverProgressResetsItsOwnStallClockWithoutBlamingClients() {
        readiness.observe(player, new Object(), null, false);
        assertFalse(readiness.serverProgress(0, 2, false, 0, 2, false));
        now.set(49);
        assertFalse(readiness.serverProgress(1, 2, false, 0, 2, false));
        now.set(98);
        assertFalse(readiness.serverProgress(1, 2, false, 0, 2, false));
        now.set(99);
        assertTrue(readiness.serverProgress(1, 2, false, 0, 2, false));
        assertEquals(List.of(), readiness.blockedClients());
    }

    @Test void operationDeadlineSurvivesTokenAndConnectionChanges() {
        readiness.serverProgress(2, 2, true, 2, 2, true);
        readiness.observe(player, first, 1L, false);
        readiness.acknowledge(player, first, 1);
        now.set(80);
        readiness.observe(player, first, 2L, false);
        readiness.acknowledge(player, first, 1);
        now.set(99);
        readiness.observe(player, replacement, 3L, false);
        assertEquals(List.of(), readiness.blockedClients());
        now.set(100);
        readiness.acknowledge(player, first, 3);
        assertEquals(List.of(player), readiness.blockedClients());
        assertFalse(readiness.beginDisconnect(player, replacement, 3));
        assertTrue(readiness.diagnostics(null).contains("status=CLIENTS_BLOCKED"));
        readiness.acknowledge(player, replacement, 3);
        assertEquals(List.of(), readiness.blockedClients());
        readiness.observe(player, replacement, 4L, false);
        assertEquals(List.of(player), readiness.blockedClients());
        readiness.offline(player);
        assertEquals(List.of(), readiness.blockedClients());
    }

    @Test void disconnectDispositionTracksTheCurrentTokenAndConnection() {
        var automatic = disconnectRequested();
        automatic.acknowledge(player, first, 1);
        automatic.observe(player, first, 2L, true);
        assertTrue(automatic.disconnecting(player, first));
        assertEquals(List.of(player), automatic.blockedClients());

        automatic.observe(player, replacement, 3L, false);
        assertFalse(automatic.beginDisconnect(player, first, 1));
        assertFalse(automatic.beginDisconnect(player, replacement, 2));
        assertTrue(automatic.beginDisconnect(player, replacement, 3));
        automatic.disconnectRejected(player, replacement, true);
        assertFalse(automatic.beginDisconnect(player, replacement, 3));
        assertTrue(automatic.diagnostics(null).contains("DISCONNECT_FAILED"));
        now.set(200);
        assertTrue(automatic.beginDisconnect(player, replacement, 3));
        automatic.disconnectRejected(player, replacement, false);
        assertFalse(automatic.beginDisconnect(player, replacement, 3));
        now.set(300);
        assertTrue(automatic.beginDisconnect(player, replacement, 3));
        automatic.offline(player);
        assertEquals(List.of(), automatic.blockedClients());
    }

    @Test void failedDisconnectKeepsAcceptingCurrentReadinessDuringTheRetryInterval() {
        var automatic = disconnectRequested();
        automatic.disconnectRejected(player, first, true);

        assertFalse(automatic.disconnecting(player, first));
        automatic.observe(player, first, 2L, false);
        assertTrue(automatic.diagnostics(null).contains("DISCONNECT_FAILED"));
        assertFalse(automatic.beginDisconnect(player, first, 2));
        automatic.acknowledge(player, first, 1);
        automatic.acknowledge(player, replacement, 2);
        assertEquals(List.of(player), automatic.blockedClients());

        automatic.acknowledge(player, first, 2);
        assertEquals(List.of(), automatic.blockedClients());
        assertTrue(automatic.diagnostics(null).contains("status=READY"));
    }

    private ActivePhaseReadiness disconnectRequested() {
        var automatic = readiness(ActivePhaseClientStallPolicy.DISCONNECT);
        automatic.serverProgress(2, 2, true, 2, 2, true);
        automatic.observe(player, first, 1L, false);
        now.set(100);
        assertTrue(automatic.beginDisconnect(player, first, 1));
        return automatic;
    }
}
