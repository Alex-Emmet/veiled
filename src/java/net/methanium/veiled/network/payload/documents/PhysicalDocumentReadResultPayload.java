package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.items.document.DocumentReadService.Snapshot;
import net.methanium.veiled.game.items.document.DocumentRecord;
import net.methanium.veiled.network.codec.common.BoundedCodecPrimitives;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PhysicalDocumentReadResultPayload(UUID requestId, Result result) implements CustomPacketPayload {
    public sealed interface Result permits Success, Rejection {}
    public record Success(UUID matchId, Snapshot document) implements Result {}
    public enum Rejection implements Result { STALE_POPUP, DENIED, NOT_HELD, NOT_A_DOCUMENT, UNAVAILABLE }

    public static final Type<PhysicalDocumentReadResultPayload> TYPE = new Type<>(Veiled.id("physical_document_read_result_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PhysicalDocumentReadResultPayload> CODEC =
        StreamCodec.of(PhysicalDocumentReadResultPayload::write, PhysicalDocumentReadResultPayload::read);

    private static void write(RegistryFriendlyByteBuf buf, PhysicalDocumentReadResultPayload payload) {
        buf.writeUUID(payload.requestId());
        switch (payload.result()) {
            case Rejection rejection -> {
                buf.writeBoolean(false);
                buf.writeEnum(rejection);
            }
            case Success success -> {
                buf.writeBoolean(true);
                var document = success.document();
                buf.writeUUID(success.matchId());
                buf.writeUUID(document.itemId());
                buf.writeUUID(document.documentId());
                buf.writeVarLong(document.revision());
                buf.writeEnum(document.kind());
                buf.writeUtf(document.text(), 4096);
                BoundedCodecPrimitives.optional(buf, document.author(), BoundedCodecPrimitives::uuid);
                BoundedCodecPrimitives.list(buf, document.signatures(), BoundedCodecPrimitives::uuid);
                BoundedCodecPrimitives.optional(buf, document.recipient(), BoundedCodecPrimitives::uuid);
            }
        }
    }

    private static PhysicalDocumentReadResultPayload read(RegistryFriendlyByteBuf buf) {
        UUID request = buf.readUUID();
        if (!buf.readBoolean()) return new PhysicalDocumentReadResultPayload(request, buf.readEnum(Rejection.class));
        UUID match = buf.readUUID();
        var document = new Snapshot(buf.readUUID(), buf.readUUID(), buf.readVarLong(),
            buf.readEnum(DocumentRecord.Kind.class), buf.readUtf(4096),
            BoundedCodecPrimitives.optional(buf, BoundedCodecPrimitives::uuid),
            BoundedCodecPrimitives.readList(buf, BoundedCodecPrimitives::uuid, "Too many document signatures: "),
            BoundedCodecPrimitives.optional(buf, BoundedCodecPrimitives::uuid));
        return new PhysicalDocumentReadResultPayload(request, new Success(match, document));
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
