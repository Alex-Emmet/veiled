package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SkipPromptPayload(UUID promptId) implements CustomPacketPayload {
    public static final CustomPacketPayload.Type<SkipPromptPayload> TYPE =
        new CustomPacketPayload.Type<>(Veiled.id("skip_prompt"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SkipPromptPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), SkipPromptPayload::promptId,
        SkipPromptPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

}
