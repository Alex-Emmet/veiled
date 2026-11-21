package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.payload.inventory.PopupStatePayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class PopupStatePayloadTest {
    private static RegistryFriendlyByteBuf buffer() {
        return new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
    }

    private static PopupStatePayload roundTrip(PopupStatePayload payload) {
        var buf = buffer();
        PopupStatePayload.CODEC.encode(buf, payload);
        var decoded = PopupStatePayload.CODEC.decode(buf);
        assertEquals(0, buf.readableBytes());
        return decoded;
    }

    @Test void openStorageAndActionPagesRoundTrip() {
        var folder = new PopupStatePayload(7, true, UUID.randomUUID(), UUID.randomUUID(), 3, 4, 5,
            List.of(24, 25, 26, 27, 28, 29), 9);
        assertEquals(folder, roundTrip(folder));
        var action = new PopupStatePayload(7, true, UUID.randomUUID(), UUID.randomUUID(), 0, 0, 1, List.of(), 10);
        assertEquals(action, roundTrip(action));
    }

    @Test void closedPayloadCarriesNoPageSlots() {
        var closed = PopupStatePayload.closed(7, 11);
        assertEquals(closed, roundTrip(closed));
        assertEquals(1, closed.pageCount());
        assertTrue(closed.containerSlots().isEmpty());
        assertThrows(IllegalArgumentException.class,
            () -> new PopupStatePayload(7, false, null, null, -1, 0, 2, List.of(), 11));
        assertThrows(IllegalArgumentException.class,
            () -> new PopupStatePayload(7, false, null, null, -1, 0, 1, List.of(0), 11));
    }

    @Test void impossiblePageCombinationsAreRejected() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, id, id, 0, 5, 5, List.of(0), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, id, id, 0, 0, 0, List.of(0), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, id, id, 0, 0, 1, List.of(-1), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, id, id, 0, 0, 1, List.of(2, 2), 1));
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, null, id, 0, 0, 1, List.of(), 1));
    }

    @Test void oversizedSlotListsAreRejectedBeforeAllocation() {
        UUID id = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new PopupStatePayload(7, true, id, id, 0, 0, 1,
            List.of(0, 1, 2, 3, 4, 5, 6), 1));
        var buf = buffer();
        buf.writeVarInt(7);
        buf.writeBoolean(true);
        buf.writeUUID(id);
        buf.writeUUID(id);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(1);
        buf.writeVarInt(Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> PopupStatePayload.CODEC.decode(buf));
    }

    @Test void theChangedLayoutUsesANewPayloadIdentity() {
        assertEquals("veiled:popup_state_v2", PopupStatePayload.TYPE.id().toString());
    }
}
