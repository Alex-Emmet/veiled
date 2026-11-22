package net.methanium.veiled.network.payload.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyTutorialStatusPayload(UUID contextId, long sequence, Status status) implements CustomPacketPayload {
    public enum Status { UNAVAILABLE, AVAILABLE, WRITING, ACTIVE, RESUMABLE, PAUSED, UNSUPPORTED, COMPLETED, SKIPPED, LOADING, STORAGE_UNAVAILABLE, INVALID_CHECKPOINT }

    public static final Type<LobbyTutorialStatusPayload> TYPE = new Type<>(Veiled.id("lobby_tutorial_status_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyTutorialStatusPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, LobbyTutorialStatusPayload::contextId,
        ByteBufCodecs.VAR_LONG, LobbyTutorialStatusPayload::sequence,
        StreamCodec.of((buffer, value) -> buffer.writeEnum(value), buffer -> buffer.readEnum(Status.class)),
        LobbyTutorialStatusPayload::status, LobbyTutorialStatusPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
