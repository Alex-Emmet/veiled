package net.methanium.veiled.network.payload.gameplay.spatial;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationPieceFailurePayload(NavigationPieceAddress address, NavigationReadFailureKind kind) implements CustomPacketPayload {
    public NavigationPieceFailurePayload {
        Objects.requireNonNull(address);
        Objects.requireNonNull(kind);
    }

    public static final Type<NavigationPieceFailurePayload> TYPE = new Type<>(Veiled.id("navigation_piece_failure"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationPieceFailurePayload> CODEC = StreamCodec.of(
        (output, value) -> {
            NavigationPieceAddress.CODEC.encode(output, value.address());
            output.writeEnum(value.kind());
        }, input -> new NavigationPieceFailurePayload(NavigationPieceAddress.CODEC.decode(input), input.readEnum(NavigationReadFailureKind.class)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
