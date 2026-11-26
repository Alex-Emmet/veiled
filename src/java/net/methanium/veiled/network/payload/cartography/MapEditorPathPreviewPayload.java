package net.methanium.veiled.network.payload.cartography;

import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.navigation.CompiledPathPreview.Manifest;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorPathPreviewPayload(UUID sessionId, long draftRevision, long worldRevision,
        long pathSourceRevision, long repositoryRevision, Manifest preview) implements CustomPacketPayload {
    public static final Type<MapEditorPathPreviewPayload> TYPE = new Type<>(Veiled.id("map_editor_path_preview_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorPathPreviewPayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUUID(value.sessionId);
            buffer.writeVarLong(value.draftRevision);
            buffer.writeVarLong(value.worldRevision);
            buffer.writeVarLong(value.pathSourceRevision);
            buffer.writeVarLong(value.repositoryRevision);
            buffer.writeUUID(value.preview.id());
            buffer.writeBytes(HexFormat.of().parseHex(value.preview.sourceDigest()));
            buffer.writeBytes(HexFormat.of().parseHex(value.preview.semanticsDigest()));
        }, buffer -> new MapEditorPathPreviewPayload(buffer.readUUID(), buffer.readVarLong(), buffer.readVarLong(),
            buffer.readVarLong(), buffer.readVarLong(), new Manifest(buffer.readUUID(), digest(buffer), digest(buffer))));

    public MapEditorPathPreviewPayload {
        if (draftRevision < 0 || worldRevision < 0 || pathSourceRevision < 0 || repositoryRevision < -1)
            throw new IllegalArgumentException("Invalid path preview revision");
    }

    private static String digest(RegistryFriendlyByteBuf buffer) {
        var bytes = new byte[32];
        buffer.readBytes(bytes);
        return HexFormat.of().formatHex(bytes);
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
