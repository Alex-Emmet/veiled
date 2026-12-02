package net.methanium.veiled.map.authoring.target;

import java.util.regex.Pattern;

public final class EditorTargetProjection {
    private static final Pattern SLOT = Pattern.compile("playerSlots\\[(\\d+)]\\.(house|meetingSeat)(?:\\..*)?");
    private static final Pattern EXECUTION = Pattern.compile("executionPositions\\[(\\d+)](?:\\..*)?");

    private EditorTargetProjection() {}

    public static EditorTarget fromValidationPath(String path) {
        if (path.equals("daySpawn") || path.startsWith("daySpawn.")) return EditorTarget.daySpawn();
        if (path.equals("meetingArea") || path.startsWith("meetingArea.")) return EditorTarget.meetingArea();
        var slot = SLOT.matcher(path);
        if (slot.matches()) return new EditorTarget(
            slot.group(2).equals("house") ? EditorTargetKind.HOUSE : EditorTargetKind.SEAT,
            Integer.parseInt(slot.group(1)));
        var execution = EXECUTION.matcher(path);
        return execution.matches() ? new EditorTarget(EditorTargetKind.EXECUTION, Integer.parseInt(execution.group(1))) : null;
    }
}
