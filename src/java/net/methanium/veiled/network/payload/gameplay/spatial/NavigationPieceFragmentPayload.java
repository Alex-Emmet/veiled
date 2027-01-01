package net.methanium.veiled.network.payload.gameplay.spatial;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationPieceFragmentPayload(NavigationPieceAddress address, int length, int index, byte[] bytes)
        implements CustomPacketPayload {
    public static final int FRAGMENT_BYTES = 16384;

    public NavigationPieceFragmentPayload {
        if (length < 1 || length > NavigationFragmentLayout.MAX_PIECE_BYTES
                || bytes.length != NavigationFragmentLayout.length(length, FRAGMENT_BYTES, index))
            throw new IllegalArgumentException("Invalid navigation fragment");
    }

    public static final Type<NavigationPieceFragmentPayload> TYPE = new Type<>(Veiled.id("navigation_piece_fragment"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationPieceFragmentPayload> CODEC = StreamCodec.of(
        (output, value) -> {
            NavigationPieceAddress.CODEC.encode(output, value.address());
            output.writeVarInt(value.length());
            output.writeVarInt(value.index());
            output.writeByteArray(value.bytes());
        }, input -> new NavigationPieceFragmentPayload(NavigationPieceAddress.CODEC.decode(input), input.readVarInt(), input.readVarInt(),
            input.readByteArray(FRAGMENT_BYTES)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
