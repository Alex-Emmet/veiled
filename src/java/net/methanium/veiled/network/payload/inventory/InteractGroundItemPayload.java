package net.methanium.veiled.network.payload.inventory;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record InteractGroundItemPayload(UUID nonce, UUID operationId, UUID matchId, int entityId, UUID entityUuid,
        UUID expectedItemId, long expectedRevision) implements CustomPacketPayload {
    public static final Type<InteractGroundItemPayload> TYPE = new Type<>(Veiled.id("interact_ground_item_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, InteractGroundItemPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.nonce());
            buf.writeUUID(payload.operationId());
            buf.writeUUID(payload.matchId());
            buf.writeVarInt(payload.entityId());
            buf.writeUUID(payload.entityUuid());
            buf.writeBoolean(payload.expectedItemId() != null);
            if (payload.expectedItemId() != null) buf.writeUUID(payload.expectedItemId());
            buf.writeVarLong(payload.expectedRevision());
        },
        buf -> new InteractGroundItemPayload(buf.readUUID(), buf.readUUID(), buf.readUUID(), buf.readVarInt(), buf.readUUID(),
            buf.readBoolean() ? buf.readUUID() : null, buf.readVarLong()));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
