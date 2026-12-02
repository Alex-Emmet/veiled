package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestDocumentPayload(UUID matchId, UUID requestId, UUID notebookId, int page) implements CustomPacketPayload {
    public static final Type<RequestDocumentPayload> TYPE = new Type<>(Veiled.id("request_document_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestDocumentPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.notebookId()); buf.writeVarInt(value.page()); },
        buf -> new RequestDocumentPayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
