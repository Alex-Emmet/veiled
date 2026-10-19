package net.methanium.veiled.map;

public sealed interface MapEditorAction {
    record Place(EditorTarget target) implements MapEditorAction {}
    record Clear(EditorTarget target) implements MapEditorAction {}
    record Goto(EditorTarget target) implements MapEditorAction {}
    record Resize(EditorTarget target, double radius) implements MapEditorAction {}
    record SetVerticalTolerance(EditorTarget target, double tolerance) implements MapEditorAction {}
    record Rotate(EditorTarget target, float yaw, float pitch) implements MapEditorAction {}
    record Undo() implements MapEditorAction {}
    record Redo() implements MapEditorAction {}
    record AddSlot() implements MapEditorAction {}
    record InsertSlot(int index) implements MapEditorAction {}
    record RemoveSlot(int index) implements MapEditorAction {}
    record MoveSlot(int from, int to) implements MapEditorAction {}
    record SwapSlots(int first, int second) implements MapEditorAction {}
    record AddExecution(double radius) implements MapEditorAction {}
    record RemoveExecution(int index) implements MapEditorAction {}
    record SetPlayAreaRadius(double radius) implements MapEditorAction {}
    record SetPlayAreaCenter() implements MapEditorAction {}
    record SetVerticalBounds(int minY, int maxY) implements MapEditorAction {}
    record SetDisplayName(String name) implements MapEditorAction {}
    record SetGameDefault(String setting, String value) implements MapEditorAction {}
    record Save() implements MapEditorAction {}
    record SaveDraft() implements MapEditorAction {}
    record SaveAndExit() implements MapEditorAction {}
    record Cancel() implements MapEditorAction {}
    record InspectAcoustic() implements MapEditorAction {}
    record FitVerticalBounds() implements MapEditorAction {}
    record SaveDraftAndExit() implements MapEditorAction {}
    record Exit() implements MapEditorAction {}
}
