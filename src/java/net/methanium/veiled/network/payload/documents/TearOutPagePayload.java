package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record TearOutPagePayload(UUID matchId, UUID requestId, UUID notebookId, int page, int destinationSlot, long revision)
        implements CustomPacketPayload {
    public TearOutPagePayload(UUID matchId, UUID notebookId, int page, int destinationSlot) {
        this(matchId, UUID.randomUUID(), notebookId, page, destinationSlot, -1);
    }

    public TearOutPagePayload(UUID matchId, UUID notebookId, int page, int destinationSlot, long revision) {
        this(matchId, UUID.randomUUID(), notebookId, page, destinationSlot, revision);
    }
    public static final Type<TearOutPagePayload> TYPE = new Type<>(Veiled.id("tear_out_page"));
    public static final StreamCodec<RegistryFriendlyByteBuf, TearOutPagePayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.requestId()); buf.writeUUID(value.notebookId());
            buf.writeVarInt(value.page()); buf.writeVarInt(value.destinationSlot()); buf.writeVarLong(value.revision()); },
        buf -> new TearOutPagePayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt(),
            buf.readVarInt(), buf.readVarLong()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
