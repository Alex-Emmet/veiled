package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.map.cartography.raster.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.cartography.raster.PixelSpan;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** A bounded preview, not a document mutation. */
public record WorldBrushStatePayload(UUID sessionId, String pageId, boolean recording, boolean outline, int cells, List<PixelSpan> preview) implements CustomPacketPayload {
    public static final int PREVIEW_SPANS = 1024;
    public WorldBrushStatePayload { preview = List.copyOf(preview); if (preview.size() > PREVIEW_SPANS) throw new IllegalArgumentException("Preview is too large"); }
    public static final Type<WorldBrushStatePayload> TYPE = new Type<>(Veiled.id("world_brush_state"));
    public static final StreamCodec<RegistryFriendlyByteBuf, WorldBrushStatePayload> CODEC = StreamCodec.of((buffer, value) -> {
        buffer.writeUUID(value.sessionId()); buffer.writeUtf(value.pageId(), 80); buffer.writeBoolean(value.recording()); buffer.writeBoolean(value.outline()); buffer.writeVarInt(value.cells());
        buffer.writeVarInt(value.preview().size());
        for (var span : value.preview()) { buffer.writeVarInt(span.x()); buffer.writeVarInt(span.y()); buffer.writeVarInt(span.length()); buffer.writeInt(span.color()); }
    }, buffer -> {
        var session = buffer.readUUID(); var page = buffer.readUtf(80); boolean recording = buffer.readBoolean(), outline = buffer.readBoolean(); int cells = buffer.readVarInt();
        int count = buffer.readVarInt(); if (count < 0 || count > PREVIEW_SPANS) throw new IllegalArgumentException("Invalid preview size");
        var spans = new java.util.ArrayList<PixelSpan>(count);
        for (int i = 0; i < count; i++) spans.add(new PixelSpan(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readInt()));
        return new WorldBrushStatePayload(session, page, recording, outline, cells, spans);
    });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
