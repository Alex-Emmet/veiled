package net.methanium.veiled.network.payload.spatial;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record LobbyTutorialActionPayload(UUID contextId, long sequence, Action action) implements CustomPacketPayload {
    public enum Action { START, RESUME, PAUSE, SKIP, REPLAY }

    public static final Type<LobbyTutorialActionPayload> TYPE = new Type<>(Veiled.id("lobby_tutorial_action_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, LobbyTutorialActionPayload> CODEC = StreamCodec.composite(
        UUIDUtil.STREAM_CODEC, LobbyTutorialActionPayload::contextId,
        ByteBufCodecs.VAR_LONG, LobbyTutorialActionPayload::sequence,
        StreamCodec.of((buffer, value) -> buffer.writeEnum(value), buffer -> buffer.readEnum(Action.class)),
        LobbyTutorialActionPayload::action, LobbyTutorialActionPayload::new);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
