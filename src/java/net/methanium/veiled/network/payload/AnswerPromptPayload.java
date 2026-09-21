package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record AnswerPromptPayload(UUID promptId, boolean skipped, String targetJson) implements CustomPacketPayload {
    public static final Type<AnswerPromptPayload> TYPE = new Type<>(Veiled.id("answer_prompt"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AnswerPromptPayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), AnswerPromptPayload::promptId,
        ByteBufCodecs.BOOL, AnswerPromptPayload::skipped,
        ByteBufCodecs.STRING_UTF8, AnswerPromptPayload::targetJson,
        AnswerPromptPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
