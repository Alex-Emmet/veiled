package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.validation.*;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record CartographyEditorDeltaPayload(UUID sessionId, long previousRevision, long revision, byte[] bytes)
        implements CustomPacketPayload {
    public static final Type<CartographyEditorDeltaPayload> TYPE = new Type<>(Veiled.id("cartography_editor_delta"));
    public static final StreamCodec<RegistryFriendlyByteBuf, CartographyEditorDeltaPayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUUID(value.sessionId()); buffer.writeVarLong(value.previousRevision()); buffer.writeVarLong(value.revision());
            buffer.writeByteArray(value.bytes());
        }, buffer -> new CartographyEditorDeltaPayload(buffer.readUUID(), buffer.readVarLong(), buffer.readVarLong(),
            buffer.readByteArray(CartographyLimits.ACTION_BYTES)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
