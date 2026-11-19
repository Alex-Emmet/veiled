package net.methanium.veiled.game.session;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.infrastructure.acoustic.access.RoomOwnership;

class RoomOwnershipTest {
    @Test void onlyAssignedPlayersOwnRoomsIncludingDeadAndDisconnectedPlayers() {
        var session = TestSessionFactory.create(3);
        session.players().forEach(player -> player.setSeatIndex(-1));
        assertTrue(RoomOwnership.from(session).owners().isEmpty());
        var players = session.players().stream().toList();
        players.get(0).setSeatIndex(0);
        players.get(0).markDead();
        players.get(1).setSeatIndex(1);
        players.get(1).setConnected(false);
        var ownership = RoomOwnership.from(session);
        assertEquals(2, ownership.owners().size());
        assertEquals(players.get(0).id(), ownership.owners().get(session.runtimePositions().houseRoom(0)));
        assertEquals(players.get(1).id(), ownership.owners().get(session.runtimePositions().houseRoom(1)));
        assertFalse(ownership.owners().containsKey(session.runtimePositions().houseRoom(2)));
        assertThrows(UnsupportedOperationException.class, () -> ownership.owners().clear());
        players.get(2).setSeatIndex(0);
        assertThrows(IllegalStateException.class, () -> RoomOwnership.from(session));
    }
}
