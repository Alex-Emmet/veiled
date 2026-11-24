package net.methanium.veiled.server.hosting;

import static org.junit.jupiter.api.Assertions.*;

import com.mojang.authlib.GameProfile;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.methanium.veiled.hosting.HostingConfiguration.AdmissionLimits;
import net.methanium.veiled.hosting.protocol.session.HostedSessionId;
import net.methanium.veiled.hosting.protocol.session.PeerId;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.junit.jupiter.api.Test;

class HostedAdmissionCapacityTest {
    @Test
    void transitionRechecksActiveCapacityAndReleasesOnlyItsPendingSlot() {
        var slots = new HostedAdmissions.Connections(new AdmissionLimits(2, 1));
        var first = new Connection(PacketFlow.SERVERBOUND);
        var second = new Connection(PacketFlow.SERVERBOUND);
        var third = new Connection(PacketFlow.SERVERBOUND);
        var firstEntry = reserve(slots, first, UUID.randomUUID());
        var secondEntry = reserve(slots, second, UUID.randomUUID());

        assertFalse(slots.canReserve(first));
        assertFalse(slots.canReserve(third));
        assertTrue(slots.canAdmit(firstEntry.verified.id()));
        assertTrue(slots.canAdmit(secondEntry.verified.id()));

        assertTrue(slots.admit(first, firstEntry));
        assertFalse(slots.canReserve(first));
        assertTrue(slots.canReserve(third));
        var thirdEntry = reserve(slots, third, UUID.randomUUID());
        assertFalse(slots.admit(second, secondEntry));
        assertSame(secondEntry, slots.pending.get(second));
        assertSame(first, slots.owner(firstEntry.verified.id()));

        slots.remove(first);
        assertSame(thirdEntry.binding, slots.remove(third));
        assertTrue(slots.admit(second, secondEntry));
        assertTrue(slots.pending.isEmpty());
        assertEquals(1, slots.admitted.size());
    }

    @Test
    void replacementTransfersOwnershipAndLateDisconnectCannotReleaseIt() {
        var slots = new HostedAdmissions.Connections(new AdmissionLimits(2, 1));
        var account = UUID.randomUUID();
        var original = new Connection(PacketFlow.SERVERBOUND);
        var replacement = new Connection(PacketFlow.SERVERBOUND);
        var duplicate = new Connection(PacketFlow.SERVERBOUND);
        var entry = reserve(slots, original, account);
        assertTrue(slots.admit(original, entry));

        var replacing = reserve(slots, replacement, account);
        assertFalse(slots.admit(replacement, replacing));
        slots.admitted.get(original).playing = true;
        assertTrue(slots.admit(replacement, replacing));
        assertFalse(slots.admit(replacement, replacing));

        var competing = reserve(slots, duplicate, account);
        assertNull(slots.remove(original));
        assertNull(slots.remove(original));
        assertFalse(slots.admit(duplicate, competing));
        assertSame(competing.binding, slots.remove(duplicate));
        assertSame(replacement, slots.owner(account));
        assertEquals(1, slots.admitted.size());
        assertFalse(slots.canAdmit(UUID.randomUUID()));

        assertSame(replacing.binding, slots.remove(replacement));
        assertNull(slots.owner(account));
        assertTrue(slots.canAdmit(UUID.randomUUID()));
    }

    private static HostedAdmissions.PendingEntry reserve(HostedAdmissions.Connections slots, Connection connection, UUID account) {
        assertTrue(slots.canReserve(connection));
        var session = new SessionKey(new HostedSessionId(UUID.randomUUID()), 0);
        var binding = new PeerBindingRegistry.Binding(new RelayEpoch(0, session),
            new PeerId(UUID.randomUUID()), stage -> {}, System.nanoTime(), new AtomicBoolean());
        var entry = new HostedAdmissions.PendingEntry(binding, session);
        entry.verified = new GameProfile(account, "guest");
        slots.pending.put(connection, entry);
        return entry;
    }
}
