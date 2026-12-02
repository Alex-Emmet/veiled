package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.authoring.progress.EditorSaveProgress;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorSaveProgressPayload(UUID sessionId, EditorSaveProgress progress) implements CustomPacketPayload {
    public static final Type<MapEditorSaveProgressPayload> TYPE = new Type<>(Veiled.id("map_editor_save_progress_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorSaveProgressPayload> CODEC = StreamCodec.of((buffer, payload) -> {
        buffer.writeUUID(payload.sessionId());
        net.methanium.veiled.network.codec.cartography.EditorSaveProgressCodec.write(buffer, payload.progress());
    }, buffer -> new MapEditorSaveProgressPayload(buffer.readUUID(),
        net.methanium.veiled.network.codec.cartography.EditorSaveProgressCodec.read(buffer)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
