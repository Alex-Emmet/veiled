package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.document.DocumentReadService;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.network.payload.documents.PhysicalDocumentReadResultPayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

final class PhysicalDocumentReadResultCodecTest {
    private final UUID request = UUID.randomUUID();
    private final UUID match = UUID.randomUUID();

    @Test void projectsOnlyTheSnapshotOrTheSafeRejection() {
        var signer = UUID.randomUUID();
        var document = new DocumentReadService.Snapshot(UUID.randomUUID(), UUID.randomUUID(), 2, DocumentRecord.Kind.CONTRACT,
            "x".repeat(4096), null, List.of(signer), null);
        var success = new PhysicalDocumentReadResultPayload.Success(match, document);
        assertRoundTrip(success);
        assertRoundTrip(PhysicalDocumentReadResultPayload.Rejection.STALE_POPUP);
    }

    @Test void rejectsInvalidRevisionKindAndSignatureCount() {
        assertMalformed(-1, DocumentRecord.Kind.LETTER, 0);
        assertMalformed(0, DocumentRecord.Kind.PHOTOGRAPH, 0);
        assertMalformed(0, DocumentRecord.Kind.LETTER, 4097);
    }

    private void assertRoundTrip(PhysicalDocumentReadResultPayload.Result result) {
        var message = new PhysicalDocumentReadResultPayload(request, result);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            PhysicalDocumentReadResultPayload.CODEC.encode(buffer, message);
            assertEquals(message, PhysicalDocumentReadResultPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    private void assertMalformed(long revision, DocumentRecord.Kind kind, int signatures) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeUUID(request);
            buffer.writeBoolean(true);
            buffer.writeUUID(match);
            buffer.writeUUID(UUID.randomUUID());
            buffer.writeUUID(UUID.randomUUID());
            buffer.writeVarLong(revision);
            buffer.writeEnum(kind);
            buffer.writeUtf("");
            buffer.writeBoolean(false);
            buffer.writeVarInt(signatures);
            buffer.writeBoolean(false);
            assertThrows(IllegalArgumentException.class, () -> PhysicalDocumentReadResultPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
