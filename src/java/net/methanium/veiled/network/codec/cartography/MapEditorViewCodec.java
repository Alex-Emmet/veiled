package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorSlotView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class MapEditorViewCodec {
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorView> CODEC =
        StreamCodec.of(MapEditorViewCodec::write, MapEditorViewCodec::read);

    private MapEditorViewCodec() {}

    private static void write(RegistryFriendlyByteBuf buffer, MapEditorView view) {
        buffer.writeEnum(view.kind()); SpatialMetadataCodec.write(buffer, view.spatial());
        net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.writeRef(buffer,view.panorama());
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
            if (issue.target() != null) EditorTargetCodec.write(buffer, issue.target());
            net.methanium.veiled.network.codec.common.IssueLocationCodec.write(buffer, issue.location());
            buffer.writeBoolean(issue.cartography() != null);
            if (issue.cartography() != null) {
                buffer.writeUtf(issue.cartography().pageId(), 80);
                buffer.writeUtf(issue.cartography().objectId(), 80);
                buffer.writeUtf(issue.cartography().section(), 80);
            }
            switch (issue.pathSubject()) {
                case null -> buffer.writeByte(0);
                case PathIssueSubject.Point point -> {
                    buffer.writeByte(1);
                    buffer.writeUUID(point.id());
                }
                case PathIssueSubject.Link link -> {
                    buffer.writeByte(2);
                    buffer.writeUUID(link.id());
                }
                case PathIssueSubject.Binding binding -> {
                    buffer.writeByte(3);
                    PathNetworkViewCodec.writeDestination(buffer, binding.destination());
                    buffer.writeBoolean(binding.objectId() != null);
                    if (binding.objectId() != null) buffer.writeUUID(binding.objectId());
                }
            }
        }
        EditorValidationEvidenceCodec.write(buffer, view.evidence(), view.issues().size());
        buffer.writeBoolean(view.saveProgress() != null);
        if (view.saveProgress() != null) EditorSaveProgressCodec.write(buffer, view.saveProgress());
        var paths = view.pathSource();
        buffer.writeVarLong(paths.revision());
        buffer.writeVarLong(paths.points());
        buffer.writeVarLong(paths.links());
        buffer.writeVarLong(paths.bindings());
        buffer.writeVarLong(paths.repositoryRevision());
        buffer.writeVarLong(paths.publishedRevision());
    }

    private static MapEditorView read(RegistryFriendlyByteBuf buffer) {
        var kind = buffer.readEnum(net.methanium.veiled.map.model.MapKind.class);
        var spatial = SpatialMetadataCodec.read(buffer);
        var panorama = net.methanium.veiled.network.payload.setup.map.PanoramaProtocol.readRef(buffer);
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
        var vertical = buffer.readBoolean() ? new net.methanium.veiled.network.view.cartography.MapEditorVerticalBoundsView(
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
        int pageCount = MapElementCodec.count(buffer, net.methanium.veiled.map.cartography.validation.CartographyLimits.PAGES);
        var pages = new ArrayList<net.methanium.veiled.network.view.cartography.MapPageSummary>(pageCount);
        for (int i = 0; i < pageCount; i++) pages.add(new net.methanium.veiled.network.view.cartography.MapPageSummary(buffer.readUtf(80), buffer.readUtf(80)));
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
            EditorTarget target = buffer.readBoolean() ? EditorTargetCodec.read(buffer) : null;
            var location = net.methanium.veiled.network.codec.common.IssueLocationCodec.read(buffer);
            var cartography = buffer.readBoolean() ? new net.methanium.veiled.map.cartography.editing.CartographyIssueTarget(
                buffer.readUtf(80), buffer.readUtf(80), buffer.readUtf(80)) : null;
            PathIssueSubject pathSubject = switch (buffer.readUnsignedByte()) {
                case 0 -> null;
                case 1 -> new PathIssueSubject.Point(buffer.readUUID());
                case 2 -> new PathIssueSubject.Link(buffer.readUUID());
                case 3 -> new PathIssueSubject.Binding(PathNetworkViewCodec.readDestination(buffer),
                    buffer.readBoolean() ? buffer.readUUID() : null);
                default -> throw new IllegalArgumentException("Invalid path issue subject");
            };
            issues.add(new MapEditorIssueView(severity, code, path, arguments, category, target, location, cartography, pathSubject));
        }
        var evidence = EditorValidationEvidenceCodec.read(buffer, issueCount);
        var progress = buffer.readBoolean() ? EditorSaveProgressCodec.read(buffer) : null;
        return new MapEditorView(sessionId, draftRevision, viewRevision, mapId, displayName, levelId, area, vertical, day, slots, executions, issues,
            meeting, dirty, canUndo, canRedo, gameDefaults, editors, saving, undoAuthor,
            new net.methanium.veiled.network.view.cartography.CartographyEditorSummary(configured, base, pages, cartographyRevision,
                unpublished, canUndoCartography, canRedoCartography), kind, spatial, panorama, evidence, progress,
            new net.methanium.veiled.network.view.cartography.PathSourceRef(
                buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong(), buffer.readVarLong(),
                buffer.readVarLong()));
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
        buffer.writeBoolean(region.objectId() != null);
        if (region.objectId() != null) buffer.writeUUID(region.objectId());
    }

    private static MapEditorRegionView readRegion(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        return new MapEditorRegionView(buffer.readDouble(), buffer.readDouble(),
            buffer.readDouble(), buffer.readDouble(), buffer.readFloat(), buffer.readFloat(), buffer.readDouble(),
            buffer.readBoolean() ? buffer.readUUID() : null);
    }

    private static final int VERSIONED_AREA = 3;

    private static void writeArea(RegistryFriendlyByteBuf buffer, MapEditorAreaView area) {
        buffer.writeBoolean(area != null);
        if (area == null) return;
        if (area.contract().equals(net.methanium.veiled.position.boundary.BoundaryGeometryContract.V2))
            buffer.writeByte(VERSIONED_AREA);
        PlayAreaCodec.write(buffer, area.shape());
    }

    private static MapEditorAreaView readArea(RegistryFriendlyByteBuf buffer) {
        if (!buffer.readBoolean()) return null;
        var contract = net.methanium.veiled.position.boundary.BoundaryGeometryContract.V1;
        if (buffer.getUnsignedByte(buffer.readerIndex()) == VERSIONED_AREA) {
            buffer.skipBytes(1);
            contract = net.methanium.veiled.position.boundary.BoundaryGeometryContract.V2;
        }
        return new MapEditorAreaView(PlayAreaCodec.read(buffer), contract);
    }

    private static int readSize(RegistryFriendlyByteBuf buffer) {
        int size = buffer.readVarInt();
        if (size < 0 || size > 256) throw new IllegalArgumentException("Invalid editor view list size");
        return size;
    }


}
