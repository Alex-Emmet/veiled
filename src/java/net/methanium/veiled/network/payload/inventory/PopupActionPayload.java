package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PopupActionPayload(int containerId, UUID popupSessionId, long generation, UUID requestId,
        String actionId, UUID targetPlayer, UUID targetItemId) implements CustomPacketPayload {
    public static final Type<PopupActionPayload> TYPE = new Type<>(Veiled.id("popup_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PopupActionPayload> CODEC = StreamCodec.of(
        (buf, value) -> {
            buf.writeVarInt(value.containerId());
            buf.writeUUID(value.popupSessionId());
            buf.writeVarLong(value.generation());
            buf.writeUUID(value.requestId());
            buf.writeUtf(value.actionId(), 64);
            buf.writeBoolean(value.targetPlayer() != null);
            if (value.targetPlayer() != null) buf.writeUUID(value.targetPlayer());
            buf.writeBoolean(value.targetItemId() != null);
            if (value.targetItemId() != null) buf.writeUUID(value.targetItemId());
        },
        buf -> new PopupActionPayload(buf.readVarInt(), buf.readUUID(), buf.readVarLong(), buf.readUUID(),
            buf.readUtf(64), buf.readBoolean() ? buf.readUUID() : null, buf.readBoolean() ? buf.readUUID() : null));

    public PopupActionPayload(int containerId, UUID popupSessionId, long generation, UUID requestId,
            String actionId, UUID targetPlayer) {
        this(containerId, popupSessionId, generation, requestId, actionId, targetPlayer, null);
    }

    public PopupActionPayload {
        if (containerId < 0 || popupSessionId == null || generation < 0 || requestId == null
                || actionId == null || actionId.isBlank() || actionId.length() > 64) {
            throw new IllegalArgumentException("Invalid popup action");
        }
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
