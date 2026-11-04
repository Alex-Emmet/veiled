package net.methanium.veiled.network.payload.documents;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.BookReferenceViewCodec;
import net.methanium.veiled.network.view.BookReferenceView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record BookReferencePayload(BookReferenceView view) implements CustomPacketPayload {
    public static final Type<BookReferencePayload> TYPE = new Type<>(Veiled.id("book_reference"));
    public static final StreamCodec<RegistryFriendlyByteBuf, BookReferencePayload> CODEC =
        StreamCodec.composite(BookReferenceViewCodec.CODEC, BookReferencePayload::view, BookReferencePayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
