package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.PlayerGameViewCodec;
import net.methanium.veiled.network.view.gameplay.publicview.PublicMatchView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ObserverMatchViewPayload(PublicMatchView view) implements CustomPacketPayload {
    public static final Type<ObserverMatchViewPayload> TYPE = new Type<>(Veiled.id("observer_match_view_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ObserverMatchViewPayload> CODEC =
        StreamCodec.composite(PlayerGameViewCodec.PUBLIC_CODEC, ObserverMatchViewPayload::view, ObserverMatchViewPayload::new);
    @Override public Type<ObserverMatchViewPayload> type() { return TYPE; }
}
