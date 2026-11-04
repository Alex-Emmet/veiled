package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyEditorAckPayload(UUID sessionId, UUID operationId, long requestedRevision, long acceptedRevision, boolean accepted) implements CustomPacketPayload {
    public static final Type<CartographyEditorAckPayload> TYPE = new Type<>(Veiled.id("cartography_editor_ack"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyEditorAckPayload> CODEC = StreamCodec.of(
        (buffer, value) -> { buffer.writeUUID(value.sessionId()); buffer.writeUUID(value.operationId()); buffer.writeVarLong(value.requestedRevision()); buffer.writeVarLong(value.acceptedRevision()); buffer.writeBoolean(value.accepted()); },
        buffer -> new CartographyEditorAckPayload(buffer.readUUID(), buffer.readUUID(), buffer.readVarLong(), buffer.readVarLong(), buffer.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
