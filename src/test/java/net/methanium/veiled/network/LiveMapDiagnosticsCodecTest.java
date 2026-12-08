package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Diagnostics;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Request;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Scope;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class LiveMapDiagnosticsCodecTest {
    @Test
    void windowsRoundTripOnTheNewProtocolAndRejectLegacyDiagnostics() {
        var ids = IntStream.range(0, CartographyLimits.PAGE_HEADER_WINDOW).mapToObj(index -> "p" + index).toList();
        var scope = new Scope(new UUID(0, 1), 1, 0, new UUID(0, 2));
        var request = new Request(scope, new UUID(0, 3), 1, 1, "p0", new Diagnostics(ids));
        var wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            Request.CODEC.encode(wire, request);
            assertEquals(request, Request.CODEC.decode(wire));
            wire.clear();
            wire.writeUUID(scope.context()).writeVarLong(scope.sequence()).writeVarLong(scope.revision()).writeUUID(scope.document());
            wire.writeUUID(request.view()).writeVarLong(request.generation()).writeVarLong(request.serial());
            wire.writeUtf(request.page()).writeByte(4);
            assertThrows(IndexOutOfBoundsException.class, () -> Request.CODEC.decode(wire));
        } finally {
            wire.release();
        }

        assertEquals("live_map_page_request_v3", Request.TYPE.id().getPath());
        assertEquals("live_map_page_v3", LiveMapPagesProtocol.Reply.TYPE.id().getPath());
        assertThrows(IllegalArgumentException.class, () -> new Diagnostics(List.of()));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostics(List.of("p0", "p0")));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostics(List.of("invalid id")));
        assertThrows(IllegalArgumentException.class, () -> new Diagnostics(
            IntStream.rangeClosed(0, ids.size()).mapToObj(index -> "p" + index).toList()));
    }

    @Test
    void replyCannotClaimOtherPagesAndEditorMetadataRetainsItsLargerBound() {
        var max = IntStream.range(0, CartographyLimits.PAGES).mapToObj(index -> "p" + index).collect(Collectors.toSet());
        var editor = LiveMapPagesCodec.writeDiagnostics(max, CartographyLimits.PAGES);
        assertEquals(max, LiveMapPagesCodec.readDiagnostics(editor, CartographyLimits.PAGES));
        var scope = new Diagnostics(List.of("a", "b"));
        assertThrows(IllegalArgumentException.class, () -> LiveMapPagesCodec.readDiagnostics(editor, scope));

        var invalid = Set.of("b");
        assertEquals(invalid, LiveMapPagesCodec.readDiagnostics(LiveMapPagesCodec.writeDiagnostics(invalid, 2), scope));
        var foreign = LiveMapPagesCodec.writeDiagnostics(Set.of("z"), 2);
        assertThrows(IllegalArgumentException.class, () -> LiveMapPagesCodec.readDiagnostics(foreign, scope));
        assertThrows(IllegalArgumentException.class, () -> LiveMapPagesCodec.writeDiagnostics(Set.of("bad!"), 2));

        var duplicate = new byte[] {2, 1, 'a', 1, 'a'};
        assertThrows(IllegalArgumentException.class, () -> LiveMapPagesCodec.readDiagnostics(duplicate, scope));
    }
}
