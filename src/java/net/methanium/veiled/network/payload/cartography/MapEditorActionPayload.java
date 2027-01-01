package net.methanium.veiled.network.payload.cartography;

import static net.methanium.veiled.map.cartography.validation.CartographyLimits.*;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.editing.CartographyPaintSource;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.network.codec.cartography.EditorTargetCodec;
import net.methanium.veiled.network.codec.cartography.MapElementCodec;
import net.methanium.veiled.network.codec.cartography.MapHotspotCodec;
import net.methanium.veiled.network.codec.cartography.MapPaletteCodec;
import net.methanium.veiled.network.codec.cartography.MapProjectionCodec;
import net.methanium.veiled.network.codec.cartography.MapWorldRegionCodec;
import net.methanium.veiled.network.codec.cartography.PathNetworkViewCodec;
import net.methanium.veiled.network.codec.cartography.PixelCodec;
import net.methanium.veiled.network.codec.cartography.PlayAreaCodec;
import net.methanium.veiled.network.codec.common.IssueLocationCodec;
import net.methanium.veiled.network.codec.common.SpatialMetadataCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.phys.Vec3;

public record MapEditorActionPayload(UUID sessionId, long revision, UUID operationId, MapEditorAction action)
        implements CustomPacketPayload {
    public MapEditorActionPayload(UUID sessionId, long revision, MapEditorAction action) {
        this(sessionId, revision, UUID.randomUUID(), action);
    }
    public static final Type<MapEditorActionPayload> TYPE = new Type<>(Veiled.id("map_editor_action_v4"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorActionPayload> CODEC =
        StreamCodec.of(MapEditorActionPayload::write, MapEditorActionPayload::read);

    private enum Kind {
        PLACE, GOTO, RESIZE, VERTICAL_TOLERANCE, ROTATE, UNDO, REDO, ADD_SLOT,
        INSERT_SLOT, REMOVE_SLOT, MOVE_SLOT, SWAP_SLOTS, ADD_EXECUTION, REMOVE_EXECUTION,
        SAVE, SAVE_AND_EXIT, CANCEL, CLEAR, SET_PLAY_AREA_RADIUS, SET_PLAY_AREA_CENTER, SET_DISPLAY_NAME,
        SET_GAME_DEFAULT, SAVE_DRAFT, INSPECT_ACOUSTIC, SET_VERTICAL_BOUNDS, FIT_VERTICAL_BOUNDS, SAVE_DRAFT_AND_EXIT, EXIT,
        PAINT_MAP_PIXELS, CREATE_MAP, DISABLE_MAP, ADD_PAGE, REMOVE_PAGE, RENAME_PAGE, SET_BASE_PAGE, SET_MAP_SETTINGS,
        SET_PAGE_PROJECTION, ADD_MAP_ELEMENT, REPLACE_MAP_ELEMENT, REMOVE_MAP_ELEMENT,
        ADD_MAP_HOTSPOT, REPLACE_MAP_HOTSPOT, REMOVE_MAP_HOTSPOT, SET_PAGE_WORLD_REGIONS, COPY_MAP_DRAWING, CAPTURE_MAP_CORNER, ADD_RECIPROCAL_MAP_HOTSPOT, SET_PAGE_DIMENSIONS,
        START_WORLD_BRUSH, CONTROL_WORLD_BRUSH, SET_PLAY_AREA, MOVE_MAP_PAGE, DUPLICATE_MAP_PAGE, SET_MAP_PALETTE,
        UNDO_CARTOGRAPHY, REDO_CARTOGRAPHY, REDIRECT_REMOVE_PAGE, EDIT_PAGE_WINDOW, PAINT_MAP_TERRAIN,
        PUT_LOCATION, REMOVE_LOCATION, PUT_TRIGGER_VOLUME, REMOVE_TRIGGER_VOLUME, GOTO_ISSUE, RECOVER_SAVE,
        CREATE_PATH_POINT, CONNECT_PATH_POINTS, DELETE_PATH_POINT, DELETE_PATH_LINK, EDIT_PATH_BINDING,
        MOVE_PATH_POINT, SPLIT_PATH_LINK, PUT_MAP_WORLD_REGION, REMOVE_MAP_WORLD_REGION, DEPART_PATH_DESTINATION,
        SET_PATH_LINK_PREFERENCE;

        boolean pathEdit() {
            return switch (this) {
                case CREATE_PATH_POINT, CONNECT_PATH_POINTS, DELETE_PATH_POINT, DELETE_PATH_LINK, EDIT_PATH_BINDING,
                    MOVE_PATH_POINT, SPLIT_PATH_LINK, DEPART_PATH_DESTINATION, SET_PATH_LINK_PREFERENCE -> true;
                default -> false;
            };
        }
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private static void write(RegistryFriendlyByteBuf buffer, MapEditorActionPayload payload) {
        int start = buffer.writerIndex();
        buffer.writeUUID(payload.sessionId());
        buffer.writeVarLong(payload.revision());
        buffer.writeUUID(payload.operationId());
        switch (payload.action()) {
            case MapEditorAction.PutLocation value -> { buffer.writeEnum(Kind.PUT_LOCATION); SpatialMetadataCodec.location(buffer, value.location()); }
            case MapEditorAction.RemoveLocation value -> { buffer.writeEnum(Kind.REMOVE_LOCATION); buffer.writeUtf(value.id(), 80); }
            case MapEditorAction.PutTriggerVolume value -> { buffer.writeEnum(Kind.PUT_TRIGGER_VOLUME); SpatialMetadataCodec.volume(buffer, value.volume()); }
            case MapEditorAction.RemoveTriggerVolume value -> { buffer.writeEnum(Kind.REMOVE_TRIGGER_VOLUME); buffer.writeUtf(value.id(), 80); }
            case MapEditorAction.SetPlayArea value -> { buffer.writeEnum(Kind.SET_PLAY_AREA); PlayAreaCodec.write(buffer, value.area()); }
            case MapEditorAction.StartWorldBrush value -> {
                buffer.writeEnum(Kind.START_WORLD_BRUSH); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeInt(value.color());
                buffer.writeVarInt(value.diameter()); buffer.writeBoolean(value.outline()); buffer.writeBoolean(value.restrictY()); buffer.writeInt(value.minY()); buffer.writeInt(value.maxY());
                buffer.writeEnum(value.source());
            }
            case MapEditorAction.ControlWorldBrush value -> { buffer.writeEnum(Kind.CONTROL_WORLD_BRUSH); buffer.writeEnum(value.command()); }
            case MapEditorAction.PaintMapPixels value -> { buffer.writeEnum(Kind.PAINT_MAP_PIXELS); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeByteArray(PixelCodec.compress(value.spans())); }
            case MapEditorAction.EditPageWindow value -> {
                buffer.writeEnum(Kind.EDIT_PAGE_WINDOW); buffer.writeUtf(value.pageId(), ID_LENGTH);
                buffer.writeInt(value.window().left()); buffer.writeInt(value.window().top());
                buffer.writeInt(value.window().right()); buffer.writeInt(value.window().bottom()); buffer.writeBoolean(value.discardOutside());
            }
            case MapEditorAction.PaintMapTerrain value -> {
                buffer.writeEnum(Kind.PAINT_MAP_TERRAIN); buffer.writeUtf(value.pageId(), ID_LENGTH);
                buffer.writeByteArray(PixelCodec.compress(value.coverage()));
            }
            case MapEditorAction.CreateMap ignored -> buffer.writeEnum(Kind.CREATE_MAP);
            case MapEditorAction.DisableMap ignored -> buffer.writeEnum(Kind.DISABLE_MAP);
            case MapEditorAction.AddPage value -> {
                buffer.writeEnum(Kind.ADD_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.displayName(), NAME_LENGTH);
                buffer.writeBoolean(value.projection() != null);
                if (value.projection() != null) { buffer.writeVarInt(value.width()); buffer.writeVarInt(value.height()); MapProjectionCodec.write(buffer, value.projection()); }
            }
            case MapEditorAction.RemovePage value -> { buffer.writeEnum(Kind.REMOVE_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); }
            case MapEditorAction.RedirectRemovePage value -> {
                buffer.writeEnum(Kind.REDIRECT_REMOVE_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.destinationPageId(), ID_LENGTH);
            }
            case MapEditorAction.MoveMapPage value -> { buffer.writeEnum(Kind.MOVE_MAP_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeVarInt(value.index()); }
            case MapEditorAction.DuplicateMapPage value -> { buffer.writeEnum(Kind.DUPLICATE_MAP_PAGE); buffer.writeUtf(value.sourcePageId(), ID_LENGTH); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.name(), NAME_LENGTH); }
            case MapEditorAction.RenamePage value -> { buffer.writeEnum(Kind.RENAME_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.name(), NAME_LENGTH); }
            case MapEditorAction.SetBasePage value -> { buffer.writeEnum(Kind.SET_BASE_PAGE); buffer.writeUtf(value.pageId(), ID_LENGTH); }
            case MapEditorAction.SetMapSettings value -> { buffer.writeEnum(Kind.SET_MAP_SETTINGS); buffer.writeBoolean(value.automaticSelection()); buffer.writeEnum(value.fallback()); }
            case MapEditorAction.SetMapPalette value -> { buffer.writeEnum(Kind.SET_MAP_PALETTE); MapPaletteCodec.write(buffer, value.colors()); }
            case MapEditorAction.SetPageProjection value -> { buffer.writeEnum(Kind.SET_PAGE_PROJECTION); buffer.writeUtf(value.pageId(), ID_LENGTH); MapProjectionCodec.write(buffer, value.projection()); }
            case MapEditorAction.SetPageDimensions value -> { buffer.writeEnum(Kind.SET_PAGE_DIMENSIONS); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeVarInt(value.width()); buffer.writeVarInt(value.height()); buffer.writeEnum(value.mode()); }
            case MapEditorAction.AddMapElement value -> { buffer.writeEnum(Kind.ADD_MAP_ELEMENT); buffer.writeUtf(value.pageId(), ID_LENGTH); MapElementCodec.write(buffer, value.element()); }
            case MapEditorAction.ReplaceMapElement value -> { buffer.writeEnum(Kind.REPLACE_MAP_ELEMENT); buffer.writeUtf(value.pageId(), ID_LENGTH); MapElementCodec.write(buffer, value.element()); }
            case MapEditorAction.RemoveMapElement value -> { buffer.writeEnum(Kind.REMOVE_MAP_ELEMENT); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.elementId(), ID_LENGTH); }
            case MapEditorAction.AddMapHotspot value -> { buffer.writeEnum(Kind.ADD_MAP_HOTSPOT); buffer.writeUtf(value.pageId(), ID_LENGTH); MapHotspotCodec.write(buffer, value.hotspot()); }
            case MapEditorAction.AddReciprocalMapHotspot value -> { buffer.writeEnum(Kind.ADD_RECIPROCAL_MAP_HOTSPOT); buffer.writeUtf(value.pageId(), ID_LENGTH); MapHotspotCodec.write(buffer, value.hotspot()); MapHotspotCodec.write(buffer, value.reverse()); }
            case MapEditorAction.ReplaceMapHotspot value -> { buffer.writeEnum(Kind.REPLACE_MAP_HOTSPOT); buffer.writeUtf(value.pageId(), ID_LENGTH); MapHotspotCodec.write(buffer, value.hotspot()); }
            case MapEditorAction.RemoveMapHotspot value -> { buffer.writeEnum(Kind.REMOVE_MAP_HOTSPOT); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.hotspotId(), ID_LENGTH); }
            case MapEditorAction.SetPageWorldRegions value -> { buffer.writeEnum(Kind.SET_PAGE_WORLD_REGIONS); buffer.writeUtf(value.pageId(), ID_LENGTH); MapWorldRegionCodec.write(buffer, value.regions()); }
            case MapEditorAction.PutMapWorldRegion value -> {
                buffer.writeEnum(Kind.PUT_MAP_WORLD_REGION);
                buffer.writeUtf(value.pageId(), ID_LENGTH);
                MapWorldRegionCodec.writeRegion(buffer, value.region());
            }
            case MapEditorAction.RemoveMapWorldRegion value -> {
                buffer.writeEnum(Kind.REMOVE_MAP_WORLD_REGION);
                buffer.writeUtf(value.pageId(), ID_LENGTH);
                buffer.writeUtf(value.regionId(), ID_LENGTH);
            }
            case MapEditorAction.CopyMapDrawing value -> { buffer.writeEnum(Kind.COPY_MAP_DRAWING); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.sourcePageId(), ID_LENGTH); }
            case MapEditorAction.CaptureMapCorner value -> { buffer.writeEnum(Kind.CAPTURE_MAP_CORNER); buffer.writeUtf(value.pageId(), ID_LENGTH); buffer.writeUtf(value.regionId(), ID_LENGTH); buffer.writeBoolean(value.first()); buffer.writeInt(value.priority()); buffer.writeUtf(value.name(), NAME_LENGTH); }
            case MapEditorAction.CreatePathPoint value -> {
                buffer.writeEnum(Kind.CREATE_PATH_POINT);
                buffer.writeUUID(value.pointId());
                Vec3.STREAM_CODEC.encode(buffer, new Vec3(value.x(), value.y(), value.z()));
            }
            case MapEditorAction.ConnectPathPoints value -> {
                buffer.writeEnum(Kind.CONNECT_PATH_POINTS);
                buffer.writeUUID(value.linkId());
                buffer.writeUUID(value.fromId());
                buffer.writeUUID(value.toId());
                PathNetworkViewCodec.writeDirection(buffer, value.direction());
            }
            case MapEditorAction.DepartPathDestination value -> {
                buffer.writeEnum(Kind.DEPART_PATH_DESTINATION);
                buffer.writeUUID(value.destinationId());
                buffer.writeUUID(value.hubId());
                buffer.writeUUID(value.linkId());
                buffer.writeUUID(value.toId());
                PathNetworkViewCodec.writeDirection(buffer, value.direction());
            }
            case MapEditorAction.DeletePathPoint value -> {
                buffer.writeEnum(Kind.DELETE_PATH_POINT);
                buffer.writeUUID(value.pointId());
            }
            case MapEditorAction.DeletePathLink value -> {
                buffer.writeEnum(Kind.DELETE_PATH_LINK);
                buffer.writeUUID(value.linkId());
            }
            case MapEditorAction.SetPathLinkPreference value -> {
                buffer.writeEnum(Kind.SET_PATH_LINK_PREFERENCE);
                buffer.writeUUID(value.linkId());
                PathNetworkViewCodec.writePreference(buffer, value.preference());
            }
            case MapEditorAction.EditPathBinding value -> {
                buffer.writeEnum(Kind.EDIT_PATH_BINDING);
                buffer.writeBoolean(value.objectId() != null);
                if (value.objectId() != null) buffer.writeUUID(value.objectId());
                else PathNetworkViewCodec.writeDestination(buffer, value.unresolved());
                buffer.writeEnum(value.mode());
                if (value.pointId() != null) buffer.writeUUID(value.pointId());
            }
            case MapEditorAction.MovePathPoint value -> {
                buffer.writeEnum(Kind.MOVE_PATH_POINT);
                buffer.writeUUID(value.pointId());
                Vec3.STREAM_CODEC.encode(buffer, new Vec3(value.x(), value.y(), value.z()));
            }
            case MapEditorAction.SplitPathLink value -> {
                buffer.writeEnum(Kind.SPLIT_PATH_LINK);
                buffer.writeUUID(value.linkId());
                buffer.writeUUID(value.pointId());
                buffer.writeUUID(value.firstLinkId());
                buffer.writeUUID(value.secondLinkId());
                Vec3.STREAM_CODEC.encode(buffer, new Vec3(value.x(), value.y(), value.z()));
            }
            case MapEditorAction.Place action -> { buffer.writeEnum(Kind.PLACE); EditorTargetCodec.write(buffer, action.target()); }
            case MapEditorAction.Clear action -> { buffer.writeEnum(Kind.CLEAR); EditorTargetCodec.write(buffer, action.target()); }
            case MapEditorAction.SetPlayAreaRadius action -> { buffer.writeEnum(Kind.SET_PLAY_AREA_RADIUS); buffer.writeDouble(action.radius()); }
            case MapEditorAction.SetPlayAreaCenter ignored -> buffer.writeEnum(Kind.SET_PLAY_AREA_CENTER);
            case MapEditorAction.SetVerticalBounds action -> {
                buffer.writeEnum(Kind.SET_VERTICAL_BOUNDS);
                buffer.writeInt(action.minY());
                buffer.writeInt(action.maxY());
            }
            case MapEditorAction.SetDisplayName action -> { buffer.writeEnum(Kind.SET_DISPLAY_NAME); buffer.writeUtf(action.name()); }
            case MapEditorAction.SetGameDefault action -> {
                buffer.writeEnum(Kind.SET_GAME_DEFAULT);
                buffer.writeUtf(action.setting());
                buffer.writeUtf(action.value());
            }
            case MapEditorAction.Goto action -> { buffer.writeEnum(Kind.GOTO); EditorTargetCodec.write(buffer, action.target()); }
            case MapEditorAction.GotoIssue action -> {
                buffer.writeEnum(Kind.GOTO_ISSUE); buffer.writeUtf(action.code(), 256); buffer.writeUtf(action.path(), 512);
                RegistryFriendlyByteBuf.writeNullable(buffer, action.target(), EditorTargetCodec::write);
                IssueLocationCodec.write(buffer, action.location());
            }
            case MapEditorAction.Resize action -> { buffer.writeEnum(Kind.RESIZE); EditorTargetCodec.write(buffer, action.target()); buffer.writeDouble(action.radius()); }
            case MapEditorAction.SetVerticalTolerance action -> { buffer.writeEnum(Kind.VERTICAL_TOLERANCE); EditorTargetCodec.write(buffer, action.target()); buffer.writeDouble(action.tolerance()); }
            case MapEditorAction.Rotate action -> { buffer.writeEnum(Kind.ROTATE); EditorTargetCodec.write(buffer, action.target()); buffer.writeFloat(action.yaw()); buffer.writeFloat(action.pitch()); }
            case MapEditorAction.Undo ignored -> buffer.writeEnum(Kind.UNDO);
            case MapEditorAction.Redo ignored -> buffer.writeEnum(Kind.REDO);
            case MapEditorAction.UndoCartography ignored -> buffer.writeEnum(Kind.UNDO_CARTOGRAPHY);
            case MapEditorAction.RedoCartography ignored -> buffer.writeEnum(Kind.REDO_CARTOGRAPHY);
            case MapEditorAction.AddSlot ignored -> buffer.writeEnum(Kind.ADD_SLOT);
            case MapEditorAction.InsertSlot action -> { buffer.writeEnum(Kind.INSERT_SLOT); buffer.writeVarInt(action.index()); }
            case MapEditorAction.RemoveSlot action -> { buffer.writeEnum(Kind.REMOVE_SLOT); buffer.writeVarInt(action.index()); }
            case MapEditorAction.MoveSlot action -> { buffer.writeEnum(Kind.MOVE_SLOT); buffer.writeVarInt(action.from()); buffer.writeVarInt(action.to()); }
            case MapEditorAction.SwapSlots action -> { buffer.writeEnum(Kind.SWAP_SLOTS); buffer.writeVarInt(action.first()); buffer.writeVarInt(action.second()); }
            case MapEditorAction.AddExecution action -> { buffer.writeEnum(Kind.ADD_EXECUTION); buffer.writeDouble(action.radius()); }
            case MapEditorAction.RemoveExecution action -> { buffer.writeEnum(Kind.REMOVE_EXECUTION); buffer.writeVarInt(action.index()); }
            case MapEditorAction.Save ignored -> buffer.writeEnum(Kind.SAVE);
            case MapEditorAction.SaveDraft ignored -> buffer.writeEnum(Kind.SAVE_DRAFT);
            case MapEditorAction.RecoverSave ignored -> buffer.writeEnum(Kind.RECOVER_SAVE);
            case MapEditorAction.SaveAndExit ignored -> buffer.writeEnum(Kind.SAVE_AND_EXIT);
            case MapEditorAction.Cancel ignored -> buffer.writeEnum(Kind.CANCEL);
            case MapEditorAction.InspectAcoustic ignored -> buffer.writeEnum(Kind.INSPECT_ACOUSTIC);
            case MapEditorAction.FitVerticalBounds ignored -> buffer.writeEnum(Kind.FIT_VERTICAL_BOUNDS);
            case MapEditorAction.SaveDraftAndExit ignored -> buffer.writeEnum(Kind.SAVE_DRAFT_AND_EXIT);
            case MapEditorAction.Exit ignored -> buffer.writeEnum(Kind.EXIT);
        }
        if (buffer.writerIndex() - start > ACTION_BYTES)
            throw new IllegalArgumentException("Editor action exceeds size limit");
    }

    private static MapEditorActionPayload read(RegistryFriendlyByteBuf buffer) {
        return read(buffer, false);
    }

    static MapEditorActionPayload readPathEdit(RegistryFriendlyByteBuf buffer) {
        return read(buffer, true);
    }

    private static MapEditorActionPayload read(RegistryFriendlyByteBuf buffer, boolean pathOnly) {
        if (buffer.readableBytes() > ACTION_BYTES)
            throw new IllegalArgumentException("Editor action exceeds size limit");
        UUID sessionId = buffer.readUUID();
        long revision = buffer.readVarLong();
        UUID operationId = buffer.readUUID();
        var kind = buffer.readEnum(Kind.class);
        if (pathOnly && !kind.pathEdit()) throw new IllegalArgumentException("Expected a path edit");
        MapEditorAction action = switch (kind) {
            case PUT_LOCATION -> new MapEditorAction.PutLocation(SpatialMetadataCodec.location(buffer));
            case REMOVE_LOCATION -> new MapEditorAction.RemoveLocation(buffer.readUtf(80));
            case PUT_TRIGGER_VOLUME -> new MapEditorAction.PutTriggerVolume(SpatialMetadataCodec.volume(buffer));
            case REMOVE_TRIGGER_VOLUME -> new MapEditorAction.RemoveTriggerVolume(buffer.readUtf(80));
            case SET_PLAY_AREA -> new MapEditorAction.SetPlayArea(PlayAreaCodec.read(buffer));
            case START_WORLD_BRUSH -> new MapEditorAction.StartWorldBrush(buffer.readUtf(ID_LENGTH), buffer.readInt(), buffer.readVarInt(), buffer.readBoolean(), buffer.readBoolean(), buffer.readInt(), buffer.readInt(), buffer.readEnum(CartographyPaintSource.class));
            case CONTROL_WORLD_BRUSH -> new MapEditorAction.ControlWorldBrush(buffer.readEnum(MapEditorAction.ControlWorldBrush.Command.class));
            case PAINT_MAP_PIXELS -> new MapEditorAction.PaintMapPixels(buffer.readUtf(ID_LENGTH), PixelCodec.decompress(buffer.readByteArray(ACTION_BYTES)));
            case EDIT_PAGE_WINDOW -> new MapEditorAction.EditPageWindow(buffer.readUtf(ID_LENGTH),
                new MapPageWindow(buffer.readInt(), buffer.readInt(), buffer.readInt(), buffer.readInt()), buffer.readBoolean());
            case PAINT_MAP_TERRAIN -> new MapEditorAction.PaintMapTerrain(buffer.readUtf(ID_LENGTH), PixelCodec.decompress(buffer.readByteArray(ACTION_BYTES)));
            case CREATE_MAP -> new MapEditorAction.CreateMap();
            case DISABLE_MAP -> new MapEditorAction.DisableMap();
            case ADD_PAGE -> {
                String id = buffer.readUtf(ID_LENGTH), name = buffer.readUtf(NAME_LENGTH);
                yield buffer.readBoolean() ? new MapEditorAction.AddPage(id, name, MapElementCodec.count(buffer, PAGE_DIMENSION), MapElementCodec.count(buffer, PAGE_DIMENSION), MapProjectionCodec.read(buffer)) : new MapEditorAction.AddPage(id, name);
            }
            case REMOVE_PAGE -> new MapEditorAction.RemovePage(buffer.readUtf(ID_LENGTH));
            case REDIRECT_REMOVE_PAGE -> new MapEditorAction.RedirectRemovePage(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH));
            case MOVE_MAP_PAGE -> new MapEditorAction.MoveMapPage(buffer.readUtf(ID_LENGTH), MapElementCodec.count(buffer, Integer.MAX_VALUE));
            case DUPLICATE_MAP_PAGE -> new MapEditorAction.DuplicateMapPage(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH), buffer.readUtf(NAME_LENGTH));
            case RENAME_PAGE -> new MapEditorAction.RenamePage(buffer.readUtf(ID_LENGTH), buffer.readUtf(NAME_LENGTH));
            case SET_BASE_PAGE -> new MapEditorAction.SetBasePage(buffer.readUtf(ID_LENGTH));
            case SET_MAP_SETTINGS -> new MapEditorAction.SetMapSettings(buffer.readBoolean(), buffer.readEnum(CartographyDefinition.PageFallback.class));
            case SET_MAP_PALETTE -> new MapEditorAction.SetMapPalette(MapPaletteCodec.read(buffer));
            case SET_PAGE_PROJECTION -> new MapEditorAction.SetPageProjection(buffer.readUtf(ID_LENGTH), MapProjectionCodec.read(buffer));
            case SET_PAGE_DIMENSIONS -> new MapEditorAction.SetPageDimensions(buffer.readUtf(ID_LENGTH), MapElementCodec.count(buffer, PAGE_DIMENSION), MapElementCodec.count(buffer, PAGE_DIMENSION), buffer.readEnum(MapEditorAction.SetPageDimensions.Mode.class));
            case ADD_MAP_ELEMENT -> new MapEditorAction.AddMapElement(buffer.readUtf(ID_LENGTH), MapElementCodec.read(buffer));
            case REPLACE_MAP_ELEMENT -> new MapEditorAction.ReplaceMapElement(buffer.readUtf(ID_LENGTH), MapElementCodec.read(buffer));
            case REMOVE_MAP_ELEMENT -> new MapEditorAction.RemoveMapElement(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH));
            case ADD_MAP_HOTSPOT -> new MapEditorAction.AddMapHotspot(buffer.readUtf(ID_LENGTH), MapHotspotCodec.read(buffer));
            case ADD_RECIPROCAL_MAP_HOTSPOT -> new MapEditorAction.AddReciprocalMapHotspot(buffer.readUtf(ID_LENGTH), MapHotspotCodec.read(buffer), MapHotspotCodec.read(buffer));
            case REPLACE_MAP_HOTSPOT -> new MapEditorAction.ReplaceMapHotspot(buffer.readUtf(ID_LENGTH), MapHotspotCodec.read(buffer));
            case REMOVE_MAP_HOTSPOT -> new MapEditorAction.RemoveMapHotspot(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH));
            case SET_PAGE_WORLD_REGIONS -> new MapEditorAction.SetPageWorldRegions(buffer.readUtf(ID_LENGTH), MapWorldRegionCodec.read(buffer));
            case PUT_MAP_WORLD_REGION -> new MapEditorAction.PutMapWorldRegion(buffer.readUtf(ID_LENGTH), MapWorldRegionCodec.readRegion(buffer));
            case REMOVE_MAP_WORLD_REGION -> new MapEditorAction.RemoveMapWorldRegion(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH));
            case COPY_MAP_DRAWING -> new MapEditorAction.CopyMapDrawing(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH));
            case CAPTURE_MAP_CORNER -> new MapEditorAction.CaptureMapCorner(buffer.readUtf(ID_LENGTH), buffer.readUtf(ID_LENGTH), buffer.readBoolean(), buffer.readInt(), buffer.readUtf(NAME_LENGTH));
            case PLACE -> new MapEditorAction.Place(EditorTargetCodec.read(buffer));
            case CLEAR -> new MapEditorAction.Clear(EditorTargetCodec.read(buffer));
            case SET_PLAY_AREA_RADIUS -> new MapEditorAction.SetPlayAreaRadius(buffer.readDouble());
            case SET_PLAY_AREA_CENTER -> new MapEditorAction.SetPlayAreaCenter();
            case SET_VERTICAL_BOUNDS -> new MapEditorAction.SetVerticalBounds(buffer.readInt(), buffer.readInt());
            case SET_DISPLAY_NAME -> new MapEditorAction.SetDisplayName(buffer.readUtf(256));
            case SET_GAME_DEFAULT -> new MapEditorAction.SetGameDefault(buffer.readUtf(64), buffer.readUtf(256));
            case GOTO -> new MapEditorAction.Goto(EditorTargetCodec.read(buffer));
            case GOTO_ISSUE -> new MapEditorAction.GotoIssue(buffer.readUtf(256), buffer.readUtf(512),
                RegistryFriendlyByteBuf.readNullable(buffer, EditorTargetCodec::read), IssueLocationCodec.read(buffer));
            case RESIZE -> new MapEditorAction.Resize(EditorTargetCodec.read(buffer), buffer.readDouble());
            case VERTICAL_TOLERANCE -> new MapEditorAction.SetVerticalTolerance(EditorTargetCodec.read(buffer), buffer.readDouble());
            case ROTATE -> new MapEditorAction.Rotate(EditorTargetCodec.read(buffer), buffer.readFloat(), buffer.readFloat());
            case UNDO -> new MapEditorAction.Undo();
            case REDO -> new MapEditorAction.Redo();
            case UNDO_CARTOGRAPHY -> new MapEditorAction.UndoCartography();
            case REDO_CARTOGRAPHY -> new MapEditorAction.RedoCartography();
            case ADD_SLOT -> new MapEditorAction.AddSlot();
            case INSERT_SLOT -> new MapEditorAction.InsertSlot(buffer.readVarInt());
            case REMOVE_SLOT -> new MapEditorAction.RemoveSlot(buffer.readVarInt());
            case MOVE_SLOT -> new MapEditorAction.MoveSlot(buffer.readVarInt(), buffer.readVarInt());
            case SWAP_SLOTS -> new MapEditorAction.SwapSlots(buffer.readVarInt(), buffer.readVarInt());
            case ADD_EXECUTION -> new MapEditorAction.AddExecution(buffer.readDouble());
            case REMOVE_EXECUTION -> new MapEditorAction.RemoveExecution(buffer.readVarInt());
            case SAVE -> new MapEditorAction.Save();
            case SAVE_DRAFT -> new MapEditorAction.SaveDraft();
            case CREATE_PATH_POINT -> {
                var id = buffer.readUUID();
                var feet = Vec3.STREAM_CODEC.decode(buffer);
                yield new MapEditorAction.CreatePathPoint(id, feet.x(), feet.y(), feet.z());
            }
            case CONNECT_PATH_POINTS -> new MapEditorAction.ConnectPathPoints(
                buffer.readUUID(), buffer.readUUID(), buffer.readUUID(), PathNetworkViewCodec.readDirection(buffer));
            case DEPART_PATH_DESTINATION -> new MapEditorAction.DepartPathDestination(buffer.readUUID(), buffer.readUUID(),
                buffer.readUUID(), buffer.readUUID(), PathNetworkViewCodec.readDirection(buffer));
            case DELETE_PATH_POINT -> new MapEditorAction.DeletePathPoint(buffer.readUUID());
            case DELETE_PATH_LINK -> new MapEditorAction.DeletePathLink(buffer.readUUID());
            case SET_PATH_LINK_PREFERENCE -> new MapEditorAction.SetPathLinkPreference(
                buffer.readUUID(), PathNetworkViewCodec.readPreference(buffer));
            case EDIT_PATH_BINDING -> {
                var object = buffer.readBoolean() ? buffer.readUUID() : null;
                var unresolved = object == null ? PathNetworkViewCodec.readDestination(buffer) : null;
                var mode = buffer.readEnum(MapEditorAction.EditPathBinding.Mode.class);
                var point = mode == MapEditorAction.EditPathBinding.Mode.AUTOMATIC ? null : buffer.readUUID();
                yield new MapEditorAction.EditPathBinding(object, unresolved, mode, point);
            }
            case MOVE_PATH_POINT -> {
                var point = buffer.readUUID();
                var feet = Vec3.STREAM_CODEC.decode(buffer);
                yield new MapEditorAction.MovePathPoint(point, feet.x(), feet.y(), feet.z());
            }
            case SPLIT_PATH_LINK -> {
                var link = buffer.readUUID();
                var point = buffer.readUUID();
                var first = buffer.readUUID();
                var second = buffer.readUUID();
                var feet = Vec3.STREAM_CODEC.decode(buffer);
                yield new MapEditorAction.SplitPathLink(link, point, first, second, feet.x(), feet.y(), feet.z());
            }
            case RECOVER_SAVE -> new MapEditorAction.RecoverSave();
            case SAVE_AND_EXIT -> new MapEditorAction.SaveAndExit();
            case CANCEL -> new MapEditorAction.Cancel();
            case INSPECT_ACOUSTIC -> new MapEditorAction.InspectAcoustic();
            case FIT_VERTICAL_BOUNDS -> new MapEditorAction.FitVerticalBounds();
            case SAVE_DRAFT_AND_EXIT -> new MapEditorAction.SaveDraftAndExit();
            case EXIT -> new MapEditorAction.Exit();
        };
        return new MapEditorActionPayload(sessionId, revision, operationId, action);
    }


}
