package net.methanium.veiled.network;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.methanium.veiled.map.EditorTarget;
import net.methanium.veiled.map.EditorTargetKind;

final class EditorTargetProjection {
    private static final Pattern SLOT = Pattern.compile("playerSlots\\[(\\d+)]\\.(house|meetingSeat)");
    private static final Pattern EXECUTION = Pattern.compile("executionPositions\\[(\\d+)]");

    private EditorTargetProjection() {}

    static EditorTarget fromValidationPath(String path) {
        if (path.equals("daySpawn")) return EditorTarget.daySpawn();
        if (path.equals("meetingArea")) return EditorTarget.meetingArea();
        Matcher slot = SLOT.matcher(path);
        if (slot.matches()) return new EditorTarget(
            slot.group(2).equals("house") ? EditorTargetKind.HOUSE : EditorTargetKind.SEAT,
            Integer.parseInt(slot.group(1)));
        Matcher execution = EXECUTION.matcher(path);
        return execution.matches()
            ? new EditorTarget(EditorTargetKind.EXECUTION, Integer.parseInt(execution.group(1)))
            : null;
    }
}
