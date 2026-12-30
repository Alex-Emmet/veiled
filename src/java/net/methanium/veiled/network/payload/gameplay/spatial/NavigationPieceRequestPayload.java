package net.methanium.veiled.network.payload.gameplay.spatial;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record NavigationPieceRequestPayload(NavigationPieceAddress address) implements CustomPacketPayload {
    // Navigation reads have their own per-peer admission so download bursts never spend gameplay read credits.
    public static final int ADMISSION_BURST = 16, ADMISSION_REFILL = 4;
    // The server queues this many reads per peer, so the client keeps no more in flight.
    public static final int MAX_IN_FLIGHT = 8;

    public static final Type<NavigationPieceRequestPayload> TYPE = new Type<>(Veiled.id("navigation_piece_request"));
    public static final StreamCodec<RegistryFriendlyByteBuf, NavigationPieceRequestPayload> CODEC =
        NavigationPieceAddress.CODEC.map(NavigationPieceRequestPayload::new, NavigationPieceRequestPayload::address);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
