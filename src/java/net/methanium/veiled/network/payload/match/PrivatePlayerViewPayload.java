package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.view.gameplay.participant.PrivatePlayerView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PrivatePlayerViewPayload(PrivatePlayerView view) implements CustomPacketPayload {
    public static final Type<PrivatePlayerViewPayload> TYPE = new Type<>(Veiled.id("private_player_view_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PrivatePlayerViewPayload> CODEC =
        net.methanium.veiled.network.codec.common.MeasuredPayloadCodec.measure(net.methanium.veiled.debug.performance.PerformanceCounter.NETWORK_PRIVATE_VIEW_BYTES,
            StreamCodec.composite(PlayerGameViewCodec.PRIVATE_CODEC, PrivatePlayerViewPayload::view, PrivatePlayerViewPayload::new));
    @Override public Type<PrivatePlayerViewPayload> type() { return TYPE; }
}
