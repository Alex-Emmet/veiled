package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

final class PlayerDiagramLayout {
    static final double TOP_GAP = Math.toRadians(100.0);
    static final double NATIVE_NODE_SIZE = 12.0;
    static final double NATIVE_FACE_SIZE = 8.0;
    static final double NATIVE_NODE_GAP = 4.0;
    static final double NATIVE_EXECUTION_GAP = 3.0;

    private PlayerDiagramLayout() {}

    static DiagramLayout calculate(int left, int top, int right, int bottom, int seatCount, int executionSlotCount) {
        int availableWidth = Math.max(1, right - left);
        int availableHeight = Math.max(1, bottom - top);
        double usableArc = Math.PI * 2.0 - TOP_GAP;
        double nodePitch = NATIVE_NODE_SIZE + NATIVE_NODE_GAP;
        double nativeRadius = 30.0;
        if (seatCount > 1) {
            double separation = Math.min(usableArc / (seatCount - 1), TOP_GAP);
            nativeRadius = Math.max(nativeRadius, nodePitch / (2.0 * Math.sin(separation / 2.0)));
        }
        if (executionSlotCount > 0) {
            double rowWidth = executionSlotCount * NATIVE_NODE_SIZE
                + (executionSlotCount - 1) * NATIVE_EXECUTION_GAP;
            nativeRadius = Math.max(nativeRadius, rowWidth / (2.0 * Math.sin(TOP_GAP / 2.0)));
            nativeRadius = Math.max(nativeRadius, nodePitch / (1.0 - Math.cos(TOP_GAP / 2.0)));
        }
        double scale = Math.min(1.0, Math.min(availableWidth / (nativeRadius * 2 + NATIVE_NODE_SIZE),
            availableHeight / (nativeRadius * 2 + NATIVE_NODE_SIZE)));
        double radius = nativeRadius * scale;
        int nodeSize = Math.max(1, (int) Math.round(NATIVE_NODE_SIZE * scale));
        int faceSize = Math.max(1, (int) Math.round(NATIVE_FACE_SIZE * scale));
        double centerX = (left + right) / 2.0;
        double centerY = (top + bottom) / 2.0;
        List<DiagramPoint> seats = new ArrayList<>(seatCount);
        double start = -Math.PI / 2.0 + TOP_GAP / 2.0;
        if (seatCount == 1) seats.add(point(centerX, centerY, radius, Math.PI / 2.0));
        else if (seatCount > 1) {
            double step = usableArc / (seatCount - 1);
            for (int index = 0; index < seatCount; index++) seats.add(point(centerX, centerY, radius, start + step * index));
        }
        List<DiagramPoint> executions = new ArrayList<>(executionSlotCount);
        double pitch = (NATIVE_NODE_SIZE + NATIVE_EXECUTION_GAP) * scale;
        for (int index = 0; index < executionSlotCount; index++) {
            executions.add(new DiagramPoint(centerX + (index - (executionSlotCount - 1) / 2.0) * pitch, centerY - radius));
        }
        return new DiagramLayout(scale, radius, nodeSize, faceSize, centerX, centerY, List.copyOf(seats), List.copyOf(executions));
    }

    private static DiagramPoint point(double x, double y, double radius, double angle) {
        return new DiagramPoint(x + Math.cos(angle) * radius, y + Math.sin(angle) * radius);
    }
}

record DiagramPoint(double centerX, double centerY) {}

record DiagramLayout(double scale, double radius, int nodeSize, int faceSize, double centerX, double centerY,
        List<DiagramPoint> seats, List<DiagramPoint> executionSlots) {}

record DiagramViewport(int left, int top, int right, int bottom) {}
