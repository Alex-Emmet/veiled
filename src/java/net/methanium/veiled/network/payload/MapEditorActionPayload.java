package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;
import net.methanium.veiled.map.MapEditorAction;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record MapEditorActionPayload(UUID sessionId, long revision, MapEditorAction action)
        implements CustomPacketPayload {
    public static final Type<MapEditorActionPayload> TYPE = new Type<>(Veiled.id("map_editor_action"));
    public static final StreamCodec<RegistryFriendlyByteBuf, MapEditorActionPayload> CODEC =
        StreamCodec.of(MapEditorActionPayload::write, MapEditorActionPayload::read);

    private enum Kind {
        PLACE, GOTO, RESIZE, VERTICAL_TOLERANCE, ROTATE, UNDO, REDO, ADD_SLOT,
        INSERT_SLOT, REMOVE_SLOT, MOVE_SLOT, SWAP_SLOTS, ADD_EXECUTION, REMOVE_EXECUTION,
        SAVE, SAVE_AND_EXIT, CANCEL, CLEAR, SET_PLAY_AREA_RADIUS, SET_PLAY_AREA_CENTER, SET_DISPLAY_NAME,
        SET_GAME_DEFAULT, SAVE_DRAFT, INSPECT_ACOUSTIC, SET_VERTICAL_BOUNDS, FIT_VERTICAL_BOUNDS, SAVE_DRAFT_AND_EXIT, EXIT
    }

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }

    private static void write(RegistryFriendlyByteBuf buffer, MapEditorActionPayload payload) {
        buffer.writeUUID(payload.sessionId());
        buffer.writeVarLong(payload.revision());
        switch (payload.action()) {
            case MapEditorAction.Place action -> { buffer.writeEnum(Kind.PLACE); writeTarget(buffer, action.target()); }
            case MapEditorAction.Clear action -> { buffer.writeEnum(Kind.CLEAR); writeTarget(buffer, action.target()); }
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
            case MapEditorAction.Goto action -> { buffer.writeEnum(Kind.GOTO); writeTarget(buffer, action.target()); }
            case MapEditorAction.Resize action -> { buffer.writeEnum(Kind.RESIZE); writeTarget(buffer, action.target()); buffer.writeDouble(action.radius()); }
            case MapEditorAction.SetVerticalTolerance action -> { buffer.writeEnum(Kind.VERTICAL_TOLERANCE); writeTarget(buffer, action.target()); buffer.writeDouble(action.tolerance()); }
            case MapEditorAction.Rotate action -> { buffer.writeEnum(Kind.ROTATE); writeTarget(buffer, action.target()); buffer.writeFloat(action.yaw()); buffer.writeFloat(action.pitch()); }
            case MapEditorAction.Undo ignored -> buffer.writeEnum(Kind.UNDO);
            case MapEditorAction.Redo ignored -> buffer.writeEnum(Kind.REDO);
            case MapEditorAction.AddSlot ignored -> buffer.writeEnum(Kind.ADD_SLOT);
            case MapEditorAction.InsertSlot action -> { buffer.writeEnum(Kind.INSERT_SLOT); buffer.writeVarInt(action.index()); }
            case MapEditorAction.RemoveSlot action -> { buffer.writeEnum(Kind.REMOVE_SLOT); buffer.writeVarInt(action.index()); }
            case MapEditorAction.MoveSlot action -> { buffer.writeEnum(Kind.MOVE_SLOT); buffer.writeVarInt(action.from()); buffer.writeVarInt(action.to()); }
            case MapEditorAction.SwapSlots action -> { buffer.writeEnum(Kind.SWAP_SLOTS); buffer.writeVarInt(action.first()); buffer.writeVarInt(action.second()); }
            case MapEditorAction.AddExecution action -> { buffer.writeEnum(Kind.ADD_EXECUTION); buffer.writeDouble(action.radius()); }
            case MapEditorAction.RemoveExecution action -> { buffer.writeEnum(Kind.REMOVE_EXECUTION); buffer.writeVarInt(action.index()); }
            case MapEditorAction.Save ignored -> buffer.writeEnum(Kind.SAVE);
            case MapEditorAction.SaveDraft ignored -> buffer.writeEnum(Kind.SAVE_DRAFT);
            case MapEditorAction.SaveAndExit ignored -> buffer.writeEnum(Kind.SAVE_AND_EXIT);
            case MapEditorAction.Cancel ignored -> buffer.writeEnum(Kind.CANCEL);
            case MapEditorAction.InspectAcoustic ignored -> buffer.writeEnum(Kind.INSPECT_ACOUSTIC);
            case MapEditorAction.FitVerticalBounds ignored -> buffer.writeEnum(Kind.FIT_VERTICAL_BOUNDS);
            case MapEditorAction.SaveDraftAndExit ignored -> buffer.writeEnum(Kind.SAVE_DRAFT_AND_EXIT);
            case MapEditorAction.Exit ignored -> buffer.writeEnum(Kind.EXIT);
        }
    }

    private static MapEditorActionPayload read(RegistryFriendlyByteBuf buffer) {
        UUID sessionId = buffer.readUUID();
        long revision = buffer.readVarLong();
        MapEditorAction action = switch (buffer.readEnum(Kind.class)) {
            case PLACE -> new MapEditorAction.Place(readTarget(buffer));
            case CLEAR -> new MapEditorAction.Clear(readTarget(buffer));
            case SET_PLAY_AREA_RADIUS -> new MapEditorAction.SetPlayAreaRadius(buffer.readDouble());
            case SET_PLAY_AREA_CENTER -> new MapEditorAction.SetPlayAreaCenter();
            case SET_VERTICAL_BOUNDS -> new MapEditorAction.SetVerticalBounds(buffer.readInt(), buffer.readInt());
            case SET_DISPLAY_NAME -> new MapEditorAction.SetDisplayName(buffer.readUtf(256));
            case SET_GAME_DEFAULT -> new MapEditorAction.SetGameDefault(buffer.readUtf(64), buffer.readUtf(256));
            case GOTO -> new MapEditorAction.Goto(readTarget(buffer));
            case RESIZE -> new MapEditorAction.Resize(readTarget(buffer), buffer.readDouble());
            case VERTICAL_TOLERANCE -> new MapEditorAction.SetVerticalTolerance(readTarget(buffer), buffer.readDouble());
            case ROTATE -> new MapEditorAction.Rotate(readTarget(buffer), buffer.readFloat(), buffer.readFloat());
            case UNDO -> new MapEditorAction.Undo();
            case REDO -> new MapEditorAction.Redo();
            case ADD_SLOT -> new MapEditorAction.AddSlot();
            case INSERT_SLOT -> new MapEditorAction.InsertSlot(buffer.readVarInt());
            case REMOVE_SLOT -> new MapEditorAction.RemoveSlot(buffer.readVarInt());
            case MOVE_SLOT -> new MapEditorAction.MoveSlot(buffer.readVarInt(), buffer.readVarInt());
            case SWAP_SLOTS -> new MapEditorAction.SwapSlots(buffer.readVarInt(), buffer.readVarInt());
            case ADD_EXECUTION -> new MapEditorAction.AddExecution(buffer.readDouble());
            case REMOVE_EXECUTION -> new MapEditorAction.RemoveExecution(buffer.readVarInt());
            case SAVE -> new MapEditorAction.Save();
            case SAVE_DRAFT -> new MapEditorAction.SaveDraft();
            case SAVE_AND_EXIT -> new MapEditorAction.SaveAndExit();
            case CANCEL -> new MapEditorAction.Cancel();
            case INSPECT_ACOUSTIC -> new MapEditorAction.InspectAcoustic();
            case FIT_VERTICAL_BOUNDS -> new MapEditorAction.FitVerticalBounds();
            case SAVE_DRAFT_AND_EXIT -> new MapEditorAction.SaveDraftAndExit();
            case EXIT -> new MapEditorAction.Exit();
        };
        return new MapEditorActionPayload(sessionId, revision, action);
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
