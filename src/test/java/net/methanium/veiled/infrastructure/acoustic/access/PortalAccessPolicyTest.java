package net.methanium.veiled.infrastructure.acoustic.access;

import static org.junit.jupiter.api.Assertions.*;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.spatial.geometry.AcousticRoomId;

class PortalAccessPolicyTest {
    @Test void ownersGuestsOutsidersAndUnownedEntrances() {
        UUID alice = UUID.randomUUID(), bob = UUID.randomUUID(), charlie = UUID.randomUUID();
        var a = new AcousticRoomId(4);
        var b = new AcousticRoomId(8);
        var unrelated = new AcousticRoomId(12);
        var ownership = new RoomOwnership(Map.of(a, alice));
        assertTrue(PortalAccessPolicy.mayOperate(alice, null, Set.of(a, b), ownership));
        assertFalse(PortalAccessPolicy.mayOperate(bob, null, Set.of(a, b), ownership));
        assertFalse(PortalAccessPolicy.mayOperate(bob, b, Set.of(a, b), ownership));
        assertTrue(PortalAccessPolicy.mayOperate(bob, a, Set.of(a, b), ownership));
        ownership = new RoomOwnership(Map.of(a, alice, b, bob));
        for (UUID owner : Set.of(alice, bob)) assertTrue(PortalAccessPolicy.mayOperate(owner, null, Set.of(a, b), ownership));
        for (var room : Set.of(a, b)) assertTrue(PortalAccessPolicy.mayOperate(charlie, room, Set.of(a, b), ownership));
        assertFalse(PortalAccessPolicy.mayOperate(charlie, null, Set.of(a, b), ownership));
        assertFalse(PortalAccessPolicy.mayOperate(charlie, unrelated, Set.of(a, b), ownership));
        assertTrue(PortalAccessPolicy.mayOperate(charlie, null, Set.of(unrelated), ownership));
        assertTrue(PortalAccessPolicy.mayOperate(charlie, null, Set.of(), ownership));
        assertTrue(PortalAccessPolicy.mayOperate(charlie, null, Set.of(a, b), new RoomOwnership(Map.of())));
    }
}
