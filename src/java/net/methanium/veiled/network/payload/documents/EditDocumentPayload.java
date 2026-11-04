package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record EditDocumentPayload(UUID matchId, UUID requestId, UUID notebookId, int page, long revision, String text)
        implements CustomPacketPayload {
    public EditDocumentPayload(UUID matchId, UUID notebookId, int page, long revision, String text) {
        this(matchId, UUID.randomUUID(), notebookId, page, revision, text);
    }

    public static final Type<EditDocumentPayload> TYPE = new Type<>(Veiled.id("edit_document"));
    public static final StreamCodec<RegistryFriendlyByteBuf, EditDocumentPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.notebookId()); buf.writeVarInt(value.page());
            buf.writeVarLong(value.revision()); buf.writeUtf(value.text(), 4096); },
        buf -> new EditDocumentPayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt(), buf.readVarLong(), buf.readUtf(4096)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
