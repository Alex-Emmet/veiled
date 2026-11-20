package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PublicMatchViewPayload(PublicMatchView view) implements CustomPacketPayload {
    public static final Type<PublicMatchViewPayload> TYPE = new Type<>(Veiled.id("public_match_view_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PublicMatchViewPayload> CODEC =
        net.methanium.veiled.network.codec.common.MeasuredPayloadCodec.measure(net.methanium.veiled.debug.performance.PerformanceCounter.NETWORK_PUBLIC_VIEW_BYTES,
            StreamCodec.composite(PlayerGameViewCodec.PUBLIC_CODEC, PublicMatchViewPayload::view, PublicMatchViewPayload::new));
    @Override public Type<PublicMatchViewPayload> type() { return TYPE; }
}
