package net.methanium.veiled.network.payload.gameplay.action;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record AnswerPromptPayload(GameplayRequestHeader header, UUID matchId, UUID promptId, boolean skipped, AbilityTargetData target) implements CustomPacketPayload {
    public static final Type<AnswerPromptPayload> TYPE = new Type<>(Veiled.id("answer_prompt"));
    public static final StreamCodec<RegistryFriendlyByteBuf, AnswerPromptPayload> CODEC = StreamCodec.composite(
            GameplayRequestHeader.CODEC, AnswerPromptPayload::header,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), AnswerPromptPayload::matchId,
        ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString), AnswerPromptPayload::promptId,
        ByteBufCodecs.BOOL, AnswerPromptPayload::skipped,
        AbilityTargetCodec.CODEC, AnswerPromptPayload::target,
        AnswerPromptPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
