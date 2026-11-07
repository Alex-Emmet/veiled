package net.methanium.veiled.network.payload.documents;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.BookReferenceViewCodec;
import net.methanium.veiled.network.view.BookReferenceView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BookReferencePayload(java.util.UUID matchId, BookReferenceView view,
        net.methanium.veiled.network.view.PublicMatchSettingsView settings) implements CustomPacketPayload {
    public static final java.util.UUID WAITING = new java.util.UUID(0L, 0L);
    public static final Type<BookReferencePayload> TYPE = new Type<>(Veiled.id("book_reference"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BookReferencePayload> CODEC =
        StreamCodec.of((buf, payload) -> {
            buf.writeUUID(payload.matchId());
            BookReferenceViewCodec.CODEC.encode(buf, payload.view());
            buf.writeBoolean(payload.settings() != null);
            if (payload.settings() != null) net.methanium.veiled.network.PublicMatchSettingsViewCodec.CODEC.encode(buf, payload.settings());
        }, buf -> new BookReferencePayload(buf.readUUID(), BookReferenceViewCodec.CODEC.decode(buf),
            buf.readBoolean() ? net.methanium.veiled.network.PublicMatchSettingsViewCodec.CODEC.decode(buf) : null));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
