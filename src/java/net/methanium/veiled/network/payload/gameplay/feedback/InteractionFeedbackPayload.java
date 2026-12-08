package net.methanium.veiled.network.payload.gameplay.feedback;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record InteractionFeedbackPayload(java.util.UUID matchId, String translationKey, long durationTicks) implements CustomPacketPayload {
    public static final Type<InteractionFeedbackPayload> TYPE = new Type<>(Veiled.id("interaction_feedback"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InteractionFeedbackPayload> CODEC = StreamCodec.of(
        (buffer, payload) -> {
            buffer.writeBoolean(payload.matchId() != null);
            if (payload.matchId() != null) buffer.writeUUID(payload.matchId());
            buffer.writeUtf(payload.translationKey());
            buffer.writeVarLong(payload.durationTicks());
        }, buffer -> new InteractionFeedbackPayload(buffer.readBoolean() ? buffer.readUUID() : null,
            buffer.readUtf(), buffer.readVarLong()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
