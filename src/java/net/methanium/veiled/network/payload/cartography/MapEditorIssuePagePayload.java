package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.cartography.EditorIssueFilterCodec;
import net.methanium.veiled.network.codec.cartography.MapEditorViewCodec;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorIssuePagePayload(MapEditorView view, String query, String severity, String category, java.util.List<String> translatedCodes) implements CustomPacketPayload {
    public static final Type<MapEditorIssuePagePayload> TYPE = new Type<>(Veiled.id("map_editor_issue_page_v1"));
    public MapEditorIssuePagePayload { translatedCodes = java.util.List.copyOf(translatedCodes); }
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorIssuePagePayload> CODEC = StreamCodec.of(
        (buffer, value) -> {
            MapEditorViewCodec.CODEC.encode(buffer, value.view());
            EditorIssueFilterCodec.write(buffer, value.query(), value.severity(), value.category(), value.translatedCodes());
        }, buffer -> {
            var view = MapEditorViewCodec.CODEC.decode(buffer);
            var filter = EditorIssueFilterCodec.read(buffer);
            return new MapEditorIssuePagePayload(view, filter.query(), filter.severity(), filter.category(), filter.translatedCodes());
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
