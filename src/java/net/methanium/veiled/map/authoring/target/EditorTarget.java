package net.methanium.veiled.map.authoring.target;

public record EditorTarget(EditorTargetKind kind, int index) {
    public EditorTarget {
        if (kind == null) throw new IllegalArgumentException("Editor target kind is required");
        if (kind.indexed() ? index < 0 : index != 0) {
            throw new IllegalArgumentException(kind.indexed()
                ? "Editor target index must be nonnegative"
                : "Non-indexed editor targets must use index 0");
        }
    }

    public static EditorTarget daySpawn() { return new EditorTarget(EditorTargetKind.DAY_SPAWN, 0); }
    public static EditorTarget meetingArea() { return new EditorTarget(EditorTargetKind.MEETING_AREA, 0); }

    public String validationPath() {
        return switch (kind) {
            case DAY_SPAWN -> "daySpawn";
            case MEETING_AREA -> "meetingArea";
            case HOUSE -> "playerSlots[" + index + "].house";
            case SEAT -> "playerSlots[" + index + "].meetingSeat";
            case EXECUTION -> "executionPositions[" + index + "]";
        };
    }

}
