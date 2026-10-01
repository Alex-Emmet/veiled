package net.methanium.veiled.network.payload;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorOverlayPayload(UUID sessionId, String overlay, boolean enabled) implements CustomPacketPayload {
    public static final Type<MapEditorOverlayPayload> TYPE = new Type<>(Veiled.id("map_editor_overlay"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorOverlayPayload> CODEC = StreamCodec.of(
        (buffer, payload) -> { buffer.writeUUID(payload.sessionId()); buffer.writeUtf(payload.overlay()); buffer.writeBoolean(payload.enabled()); },
        buffer -> new MapEditorOverlayPayload(buffer.readUUID(), buffer.readUtf(), buffer.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
