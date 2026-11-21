package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// Commits a charged throw; cancellation uses CancelItemThrowPayload.
public record FinishItemThrowPayload(UUID nonce, UUID operationId, UUID matchId, long token, boolean entireStack)
        implements CustomPacketPayload {
    public static final Type<FinishItemThrowPayload> TYPE = new Type<>(Veiled.id("finish_item_throw_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FinishItemThrowPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, FinishItemThrowPayload::nonce,
        UUIDUtil.STREAM_CODEC, FinishItemThrowPayload::operationId,
        UUIDUtil.STREAM_CODEC, FinishItemThrowPayload::matchId,
        ByteBufCodecs.LONG, FinishItemThrowPayload::token,
        ByteBufCodecs.BOOL, FinishItemThrowPayload::entireStack,
        FinishItemThrowPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
