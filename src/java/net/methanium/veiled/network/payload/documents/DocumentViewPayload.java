package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record DocumentViewPayload(UUID matchId, UUID notebookId, UUID pageId, int page, long revision,
        String text, boolean attached) implements CustomPacketPayload {
    public static final Type<DocumentViewPayload> TYPE = new Type<>(Veiled.id("document_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, DocumentViewPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeUUID(value.matchId()); buf.writeUUID(value.notebookId()); buf.writeUUID(value.pageId());
            buf.writeVarInt(value.page()); buf.writeVarLong(value.revision()); buf.writeUtf(value.text(), 4096);
            buf.writeBoolean(value.attached());
        }, buf -> new DocumentViewPayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt(),
            buf.readVarLong(), buf.readUtf(4096), buf.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
