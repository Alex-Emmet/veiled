package net.methanium.veiled.network.payload;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SplashPayload(String titleKey, String subtitleKey, String argument, long durationTicks)
        implements CustomPacketPayload {
    public static final Type<SplashPayload> TYPE = new Type<>(Veiled.id("splash"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SplashPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8, SplashPayload::titleKey,
        ByteBufCodecs.STRING_UTF8, SplashPayload::subtitleKey,
        ByteBufCodecs.STRING_UTF8, SplashPayload::argument,
        ByteBufCodecs.VAR_LONG, SplashPayload::durationTicks,
        SplashPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
