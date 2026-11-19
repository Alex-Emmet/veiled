package net.methanium.veiled.network.payload.cartography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.cartography.EditorIssueFilterCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorIssuePageRequest(UUID sessionId, UUID reportId, int offset, String query, String severity, String category, java.util.List<String> translatedCodes) implements CustomPacketPayload {
    public static final Type<MapEditorIssuePageRequest> TYPE = new Type<>(Veiled.id("map_editor_issue_page_request_v1"));
    public MapEditorIssuePageRequest { translatedCodes = java.util.List.copyOf(translatedCodes); }
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorIssuePageRequest> CODEC = StreamCodec.of(
        (buffer, value) -> {
            buffer.writeUUID(value.sessionId());
            buffer.writeUUID(value.reportId());
            buffer.writeVarInt(value.offset());
            EditorIssueFilterCodec.write(buffer, value.query(), value.severity(), value.category(), value.translatedCodes());
        }, buffer -> {
            var session = buffer.readUUID();
            var report = buffer.readUUID();
            int offset = buffer.readVarInt();
            var filter = EditorIssueFilterCodec.read(buffer);
            return new MapEditorIssuePageRequest(session, report, offset, filter.query(), filter.severity(),
                filter.category(), filter.translatedCodes());
        });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
