package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorClosedPayload(UUID sessionId) implements CustomPacketPayload {
    public static final Type<MapEditorClosedPayload> TYPE = new Type<>(Veiled.id("map_editor_closed"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorClosedPayload> CODEC =
        StreamCodec.of((buffer, payload) -> buffer.writeUUID(payload.sessionId()),
            buffer -> new MapEditorClosedPayload(buffer.readUUID()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
