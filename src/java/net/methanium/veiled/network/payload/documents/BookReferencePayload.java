package net.methanium.veiled.network.payload.documents;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.BookReferenceViewCodec;
import net.methanium.veiled.network.view.BookReferenceView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BookReferencePayload(net.methanium.veiled.network.view.PublicReferenceDocument document) implements CustomPacketPayload {
    public static final java.util.UUID WAITING = new java.util.UUID(0L, 0L);
    public static final Type<BookReferencePayload> TYPE = new Type<>(Veiled.id("book_reference"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BookReferencePayload> CODEC =
        StreamCodec.of((buf, payload) -> {
            buf.writeUUID(payload.document().key().roomEpoch());
            buf.writeUUID(payload.matchId());
            buf.writeVarLong(payload.document().revision());
            BookReferenceViewCodec.CODEC.encode(buf, payload.view());
            buf.writeBoolean(payload.settings() != null);
            if (payload.settings() != null) net.methanium.veiled.network.PublicMatchSettingsViewCodec.CODEC.encode(buf, payload.settings());
            buf.writeVarInt(payload.document().content().issueKeys().size());
            for (var key : payload.document().content().issueKeys()) buf.writeUtf(key, 256);
        }, buf -> {
            var key = new net.methanium.veiled.network.view.ReferenceKey(buf.readUUID(), buf.readUUID());
            long revision = buf.readVarLong();
            var book = BookReferenceViewCodec.CODEC.decode(buf);
            var settings = buf.readBoolean() ? net.methanium.veiled.network.PublicMatchSettingsViewCodec.CODEC.decode(buf) : null;
            int count = buf.readVarInt();
            if (count < 0 || count > 64) throw new IllegalArgumentException("Invalid reference issue count");
            var issues = new java.util.ArrayList<String>(count);
            for (int i = 0; i < count; i++) issues.add(buf.readUtf(256));
            return new BookReferencePayload(new net.methanium.veiled.network.view.PublicReferenceDocument(key, revision,
                new net.methanium.veiled.network.view.PublicReferenceContent(book, settings, issues)));
        });

    public java.util.UUID matchId() { return document.key().matchId(); }
    public BookReferenceView view() { return document.content().book(); }
    public net.methanium.veiled.network.view.PublicMatchSettingsView settings() { return document.content().settings(); }

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
