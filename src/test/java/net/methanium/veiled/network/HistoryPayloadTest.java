package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.network.history.HistoryPagePayload;
import net.methanium.veiled.network.history.HistoryRequestPayload;
import net.methanium.veiled.network.history.HistoryTransportLimits;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class HistoryPayloadTest {
    @Test
    void requestAndPageRetainScopeCursorAndContinuation() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            var match = UUID.randomUUID();
            var head = new HistoryHead(UUID.randomUUID(), HistoryHead.Kind.KNOWLEDGE, 2);
            var request = new HistoryRequestPayload(match, head, 3, null, UUID.randomUUID());
            HistoryRequestPayload.CODEC.encode(buffer, request);
            assertEquals(request, HistoryRequestPayload.CODEC.decode(buffer));

            var bytes = new byte[HistoryTransportLimits.PAGE_BYTES];
            bytes[0] = 1;
            var page = new HistoryPagePayload(match, head, request.requestId(), UUID.randomUUID(),
                HistoryPagePayload.Status.FRAGMENT, null, bytes);
            bytes[0] = 2;
            HistoryPagePayload.CODEC.encode(buffer, page);
            var decoded = HistoryPagePayload.CODEC.decode(buffer);
            assertEquals(page.matchId(), decoded.matchId());
            assertEquals(page.head(), decoded.head());
            assertEquals(page.requestId(), decoded.requestId());
            assertEquals(page.nextCursor(), decoded.nextCursor());
            assertArrayEquals(page.body(), decoded.body());
            assertEquals(1, decoded.body()[0]);
        } finally {
            buffer.release();
        }
    }

    @Test
    void pageRejectsOversizedBodiesAndOverstatedLengths() {
        var match = UUID.randomUUID();
        var head = new HistoryHead(UUID.randomUUID(), HistoryHead.Kind.PUBLIC_ACTIONS, 1);
        assertThrows(IllegalArgumentException.class, () -> new HistoryPagePayload(match, head, 1, null,
            HistoryPagePayload.Status.RESET_REQUIRED, null, new byte[HistoryTransportLimits.PAGE_BYTES + 1]));

        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(match);
            head.write(buffer);
            buffer.writeVarLong(1);
            buffer.writeEnum(HistoryPagePayload.Status.RESET_REQUIRED);
            buffer.writeVarInt(16);
            assertThrows(IllegalArgumentException.class, () -> HistoryPagePayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
