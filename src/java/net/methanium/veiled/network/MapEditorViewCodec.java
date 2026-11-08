package net.methanium.veiled.network;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.MapEditorAreaView;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorSlotView;
import net.methanium.veiled.network.view.MapEditorView;
import net.methanium.veiled.network.view.MapEditorIssueView;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class MapEditorViewCodec {
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorView> CODEC =
        StreamCodec.of(MapEditorViewCodec::write, MapEditorViewCodec::read);

    private MapEditorViewCodec() {}

    private static void write(RegistryFriendlyByteBuf buffer, MapEditorView view) {
        buffer.writeEnum(view.kind()); SpatialMetadataCodec.write(buffer, view.spatial());
        net.methanium.veiled.network.payload.setup.PanoramaProtocol.writeRef(buffer,view.panorama());
        buffer.writeUUID(view.sessionId());
        buffer.writeVarLong(view.draftRevision());
        buffer.writeVarLong(view.viewRevision());
        buffer.writeUtf(view.mapId());
        buffer.writeUtf(view.displayName());
        buffer.writeUtf(view.levelId());
        buffer.writeVarInt(view.gameDefaults().size());
        view.gameDefaults().forEach((key, value) -> { buffer.writeUtf(key); buffer.writeUtf(value); });
        writeArea(buffer, view.playArea());
        buffer.writeBoolean(view.verticalBounds() != null);
        if (view.verticalBounds() != null) {
            buffer.writeInt(view.verticalBounds().minY());
            buffer.writeInt(view.verticalBounds().maxY());
        }
        writeRegion(buffer, view.daySpawn());
        writeRegion(buffer, view.meetingArea());
        buffer.writeBoolean(view.dirty());
        buffer.writeBoolean(view.canUndo());
        buffer.writeBoolean(view.canRedo());
        buffer.writeVarInt(view.editorNames().size());
        view.editorNames().forEach(buffer::writeUtf);
        buffer.writeBoolean(view.saving());
        buffer.writeUtf(view.undoAuthor());
        buffer.writeBoolean(view.cartography().configured());
        buffer.writeVarLong(view.cartography().revision());
        buffer.writeBoolean(view.cartography().unpublished());
        buffer.writeBoolean(view.cartography().canUndo());
        buffer.writeBoolean(view.cartography().canRedo());
        buffer.writeUtf(view.cartography().basePageId(), 80);
        buffer.writeVarInt(view.cartography().pages().size());
        for (var page : view.cartography().pages()) { buffer.writeUtf(page.id(), 80); buffer.writeUtf(page.displayName(), 80); }
        buffer.writeVarInt(view.slots().size());
        for (MapEditorSlotView slot : view.slots()) {
            buffer.writeVarInt(slot.index());
            writeRegion(buffer, slot.house());
            writeRegion(buffer, slot.seat());
        }
        buffer.writeVarInt(view.executionPositions().size());
        view.executionPositions().forEach(region -> writeRegion(buffer, region));
        buffer.writeVarInt(view.issues().size());
        for (MapEditorIssueView issue : view.issues()) {
            buffer.writeUtf(issue.severity().name());
            buffer.writeUtf(issue.code());
            buffer.writeUtf(issue.path());
            TranslationArgumentsCodec.write(buffer, issue.arguments());
            buffer.writeUtf(issue.category());
            buffer.writeBoolean(issue.target() != null);
            if (issue.target() != null) writeTarget(buffer, issue.target());
            buffer.writeBoolean(issue.location() != null);
            if (issue.location() != null) {
                buffer.writeInt(issue.location().x());
                buffer.writeInt(issue.location().y());
                buffer.writeInt(issue.location().z());
            }
            buffer.writeBoolean(issue.cartography() != null);
            if (issue.cartography() != null) {
                buffer.writeUtf(issue.cartography().pageId(), 80);
                buffer.writeUtf(issue.cartography().objectId(), 80);
                buffer.writeUtf(issue.cartography().section(), 80);
            }
        }
    }

    private static MapEditorView read(RegistryFriendlyByteBuf buffer) {
        var kind = buffer.readEnum(net.methanium.veiled.map.MapKind.class);
        var spatial = SpatialMetadataCodec.read(buffer);
        var panorama = net.methanium.veiled.network.payload.setup.PanoramaProtocol.readRef(buffer);
        var sessionId = buffer.readUUID();
        long draftRevision = buffer.readVarLong();
        long viewRevision = buffer.readVarLong();
        String mapId = buffer.readUtf();
        String displayName = buffer.readUtf();
        String levelId = buffer.readUtf();
        int settingCount = readSize(buffer);
        java.util.Map<String, String> gameDefaults = new java.util.HashMap<>();
        for (int index = 0; index < settingCount; index++) gameDefaults.put(buffer.readUtf(), buffer.readUtf());
        MapEditorAreaView area = readArea(buffer);
        var vertical = buffer.readBoolean() ? new net.methanium.veiled.network.view.MapEditorVerticalBoundsView(
            buffer.readInt(), buffer.readInt()) : null;
        MapEditorRegionView day = readRegion(buffer);
        MapEditorRegionView meeting = readRegion(buffer);
        boolean dirty = buffer.readBoolean();
        boolean canUndo = buffer.readBoolean();
        boolean canRedo = buffer.readBoolean();
        int editorCount = readSize(buffer);
        List<String> editors = new ArrayList<>(editorCount);
        for (int i = 0; i < editorCount; i++) editors.add(buffer.readUtf());
        boolean saving = buffer.readBoolean();
        String undoAuthor = buffer.readUtf();
        boolean configured = buffer.readBoolean();
        long cartographyRevision = buffer.readVarLong();
        boolean unpublished = buffer.readBoolean();
        boolean canUndoCartography = buffer.readBoolean();
        boolean canRedoCartography = buffer.readBoolean();
        String base = buffer.readUtf(80);
        int pageCount = MapElementCodec.count(buffer, net.methanium.veiled.map.cartography.CartographyLimits.PAGES);
        var pages = new ArrayList<net.methanium.veiled.network.view.MapPageSummary>(pageCount);
        for (int i = 0; i < pageCount; i++) pages.add(new net.methanium.veiled.network.view.MapPageSummary(buffer.readUtf(80), buffer.readUtf(80)));
        int slotCount = readSize(buffer);
        List<MapEditorSlotView> slots = new ArrayList<>(slotCount);
        for (int index = 0; index < slotCount; index++) {
            slots.add(new MapEditorSlotView(buffer.readVarInt(), readRegion(buffer), readRegion(buffer)));
        }
        int executionCount = readSize(buffer);
        List<MapEditorRegionView> executions = new ArrayList<>(executionCount);
        for (int index = 0; index < executionCount; index++) executions.add(readRegion(buffer));
        int issueCount = readSize(buffer);
        List<MapEditorIssueView> issues = new ArrayList<>(issueCount);
        for (int index = 0; index < issueCount; index++) {
            var severity = net.methanium.veiled.map.validation.IssueSeverity.valueOf(buffer.readUtf());
            String code = buffer.readUtf();
            String path = buffer.readUtf();
            List<String> arguments = TranslationArgumentsCodec.read(buffer);
            String category = buffer.readUtf();
            EditorTarget target = buffer.readBoolean() ? readTarget(buffer) : null;
            var location = buffer.readBoolean() ? new net.methanium.veiled.map.validation.IssueLocation(
                buffer.readInt(), buffer.readInt(), buffer.readInt()) : null;
            var cartography = buffer.readBoolean() ? new net.methanium.veiled.map.cartography.CartographyIssueTarget(
                buffer.readUtf(80), buffer.readUtf(80), buffer.readUtf(80)) : null;
            issues.add(new MapEditorIssueView(severity, code, path, arguments, category, target, location, cartography));
        }
        return new MapEditorView(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, area, vertical, day, slots, executions, issues,
            meeting, dirty, canUndo, canRedo, gameDefaults, editors, saving, undoAuthor,
            new net.methanium.veiled.network.view.CartographyEditorSummary(configured, base, pages, cartographyRevision,
                unpublished, canUndoCartography, canRedoCartography), kind, spatial, panorama);
    }

    private static void writeRegion(RegistryFriendlyByteBuf buffer, MapEditorRegionView region) {
        buffer.writeBoolean(region != null);
        if (region == null) return;
        buffer.writeDouble(region.x());
        buffer.writeDouble(region.y());
        buffer.writeDouble(region.z());
        buffer.writeDouble(region.radius());
        buffer.writeFloat(region.yaw());
        buffer.writeFloat(region.pitch());
        buffer.writeDouble(region.verticalTolerance());
    }

    private static MapEditorRegionView readRegion(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        return new MapEditorRegionView(buffer.readDouble(), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readFloat(), buffer.readFloat(), buffer.readDouble());
    }

    private static void writeArea(RegistryFriendlyByteBuf buffer, MapEditorAreaView area) {
        buffer.writeBoolean(area != null);
        if (area == null) return;
        PlayAreaCodec.write(buffer, area.shape());
    }

    private static MapEditorAreaView readArea(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        return new MapEditorAreaView(PlayAreaCodec.read(buffer));
    }

    private static int readSize(RegistryFriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        if (size < 0 || size > 256) throw new IllegalArgumentException("Invalid editor view list size");
        return size;
    }

    private static void writeTarget(RegistryFriendlyByteBuf buffer, EditorTarget target) {
        buffer.writeEnum(target.kind());
        if (target.kind().indexed()) buffer.writeVarInt(target.index());
    }

    private static EditorTarget readTarget(RegistryFriendlyByteBuf buffer) {
        EditorTargetKind kind = buffer.readEnum(EditorTargetKind.class);
        return new EditorTarget(kind, kind.indexed() ? buffer.readVarInt() : 0);
    }
}
