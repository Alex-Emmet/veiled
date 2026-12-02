package net.methanium.veiled.relay;

import net.methanium.veiled.hosting.protocol.admission.JoinReadiness;
import net.methanium.veiled.hosting.protocol.admission.TicketPurpose;
import net.methanium.veiled.hosting.protocol.session.Compatibility;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import java.security.SecureRandom;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.hosting.protocol.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RoomDirectoryTest {
    private final AtomicLong clock = new AtomicLong();
    private final SecureRandom random = new SecureRandom();
    private final TicketBook tickets = new TicketBook(random, clock::get, Duration.ofSeconds(5), 16);
    private final RoomDirectory directory = new RoomDirectory(random, clock::get, Duration.ofSeconds(10), 2, 32, tickets);
    private final Compatibility compatibility = new Compatibility("26.3", "wire1", "content1", "voice1", "relay1");
    private final JoinReadiness ready = new JoinReadiness(true, true, true, true, true, true, true);

    @Test void aCodeDoesNotAuthorizeOwnerActionsOrRedirectStaleSessions() {
        Object owner = new Object();
        var room = directory.reserve(owner, compatibility, "Host", "Map");
        assertFalse(directory.lookup(room.code()).orElseThrow().acceptingPlayers());
        assertFalse(directory.heartbeat(new Object(), room.key(), ready, true));
        assertTrue(directory.heartbeat(owner, room.key(), ready, true));
        assertTrue(directory.accepts(room.code(), room.key(), compatibility));
        assertFalse(directory.accepts(room.code(), new SessionKey(room.key().id(), room.key().generation() + 1), compatibility));
        assertFalse(directory.close(new Object(), room.key()));
        directory.controlLost(owner);
        assertTrue(directory.lookup(room.code()).isEmpty());
        assertFalse(directory.heartbeat(owner, room.key(), ready, true));
    }

    @Test void anExpiredLeaseCannotBeResurrected() {
        Object owner = new Object();
        var room = directory.reserve(owner, compatibility, "Host", "Map");
        clock.set(Duration.ofSeconds(10).toNanos());
        assertFalse(directory.heartbeat(owner, room.key(), ready, true));
        assertTrue(directory.lookup(room.code()).isEmpty());
    }

    @Test void ticketsAreSingleUsePurposeBoundAndRevokedWithTheRoom() {
        Object owner = new Object();
        var room = directory.reserve(owner, compatibility, "Host", "Map");
        var binding = new TicketBook.Binding(room.key(), 0, new PeerId(UUID.randomUUID()), TicketPurpose.GUEST_GAME_ATTACH);
        var token = tickets.issue(binding);
        assertTrue(tickets.consume(token, TicketPurpose.HOST_GAME_ATTACH).isEmpty());
        assertEquals(binding, tickets.consume(token, TicketPurpose.GUEST_GAME_ATTACH).orElseThrow());
        assertTrue(tickets.consume(token, TicketPurpose.GUEST_GAME_ATTACH).isEmpty());
        var revoked = tickets.issue(binding);
        directory.close(owner, room.key());
        assertTrue(tickets.consume(revoked, TicketPurpose.GUEST_GAME_ATTACH).isEmpty());
        assertEquals("[redacted]", token.toString());
    }

    @Test void ticketExpiryUsesTheMonotonicClock() {
        var room = directory.reserve(new Object(), compatibility, "Host", "Map");
        var token = tickets.issue(new TicketBook.Binding(room.key(), 0, new PeerId(UUID.randomUUID()), TicketPurpose.HOST_GAME_ATTACH));
        clock.set(Duration.ofSeconds(5).toNanos());
        assertTrue(tickets.consume(token, TicketPurpose.HOST_GAME_ATTACH).isEmpty());
    }
    @Test void committedMapUpdatesAreOwnerScopedMonotonicAndIdempotent() {
        Object owner=new Object();var room=directory.reserve(owner,compatibility,"Host","Initial");
        String digest="a".repeat(64);
        assertThrows(RoomDirectory.Unavailable.class,() -> directory.updateMap(new Object(),room.key(),1,"Updated",digest));
        assertEquals(2,directory.updateMap(owner,room.key(),2,"Updated",digest));
        assertEquals(2,directory.updateMap(owner,room.key(),2,"Updated",digest));
        assertEquals(2,directory.updateMap(owner,room.key(),1,"Old","b".repeat(64)));
        assertEquals("Updated",directory.lookup(room.code()).orElseThrow().mapDisplayName());
        assertThrows(IllegalArgumentException.class,() -> directory.updateMap(owner,room.key(),2,"Conflict",digest));
        clock.set(Duration.ofSeconds(10).toNanos());
        assertThrows(RoomDirectory.Unavailable.class,() -> directory.updateMap(owner,room.key(),3,"Expired",digest));
    }
}
