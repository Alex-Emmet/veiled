package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;

final class PlayerDiagramLayout {
    private PlayerDiagramLayout() {}

    static DiagramLayout calculate(int left, int top, int right, int bottom, int seatCount, int executionSlotCount) {
        return calculate(left, top, right, bottom, seatCount, executionSlotCount, PlayerDiagramStyle.DEFAULT);
    }

    static DiagramLayout calculate(int left, int top, int right, int bottom, int seatCount, int executionSlotCount,
            PlayerDiagramStyle style) {
        int availableWidth = Math.max(1, right - left);
        int availableHeight = Math.max(1, bottom - top);
        double executionArc = style.executionArcRadians();
        double usableArc = Math.PI * 2.0 - executionArc;
        double nodePitch = style.nodeSize() + style.nodeGap();
        double centerRequiredRadius = style.clockwiseSize() / 2.0 + style.centerGap() + style.nodeSize() / 2.0;
        double nativeRadius = Math.max(style.minimumRadius(), centerRequiredRadius);
        if (seatCount > 1) {
            double separation = Math.min(usableArc / (seatCount - 1), executionArc);
            nativeRadius = Math.max(nativeRadius, nodePitch / (2.0 * Math.sin(separation / 2.0)));
        }
        if (executionSlotCount > 0) {
            double rowWidth = executionSlotCount * style.nodeSize()
                + (executionSlotCount - 1) * style.executionSlotGap();
            nativeRadius = Math.max(nativeRadius, rowWidth / (2.0 * Math.sin(executionArc / 2.0)));
            nativeRadius = Math.max(nativeRadius, nodePitch / (1.0 - Math.cos(executionArc / 2.0)));
        }
        double requiredWidth = nativeRadius * 2.0 + style.nodeSize();
        double requiredHeight = nativeRadius * 2.0 + style.nodeSize();
        double scale = Math.min(1.0, Math.min(availableWidth / requiredWidth, availableHeight / requiredHeight));
        int nodeSize = Math.max(1, (int) Math.round(style.nodeSize() * scale));
        int faceSize = Math.max(1, (int) Math.round(style.faceSize() * scale));
        int clockwiseSize = Math.max(1, (int) Math.round(style.clockwiseSize() * scale));
        int hitSize = Math.max(nodeSize, (int) Math.round(style.hitSize() * scale));
        double safeRadius = nativeRadius * scale;
        double fitRadius = Math.max(0.0, Math.min((availableWidth - nodeSize) / 2.0, (availableHeight - nodeSize) / 2.0));
        double preferredRadius = safeRadius * style.preferredRadiusMultiplier();
        double radius = Math.max(safeRadius, Math.min(preferredRadius, fitRadius));
        double centerX = (left + right) / 2.0;
        double centerY = (top + bottom) / 2.0;
        List<DiagramPoint> seats = new ArrayList<>(seatCount);
        double start = -Math.PI / 2.0 + executionArc / 2.0;
        if (seatCount == 1) seats.add(point(centerX, centerY, radius, Math.PI / 2.0));
        else if (seatCount > 1) {
            double step = usableArc / (seatCount - 1);
            for (int index = 0; index < seatCount; index++) seats.add(point(centerX, centerY, radius, start + step * index));
        }
        List<DiagramPoint> executions = new ArrayList<>(executionSlotCount);
        double executionPitch = (style.nodeSize() + style.executionSlotGap()) * scale;
        for (int index = 0; index < executionSlotCount; index++) {
            double offset = index - (executionSlotCount - 1) / 2.0;
            executions.add(new DiagramPoint(centerX + offset * executionPitch, centerY - radius));
        }
        return new DiagramLayout(scale, radius, nodeSize, faceSize, clockwiseSize, hitSize, centerX, centerY, List.copyOf(seats), List.copyOf(executions));
    }

    private static DiagramPoint point(double x, double y, double radius, double angle) {
        return new DiagramPoint(x + Math.cos(angle) * radius, y + Math.sin(angle) * radius);
    }
}

record DiagramPoint(double centerX, double centerY) {}

record DiagramLayout(double scale, double radius, int nodeSize, int faceSize, int clockwiseSize, int hitSize, double centerX, double centerY,
        List<DiagramPoint> seats, List<DiagramPoint> executionSlots) {
    int scaledSize(double nativeSize) {
        return Math.max(1, (int) Math.round(nativeSize * scale));
    }
}

record DiagramViewport(int left, int top, int right, int bottom) {
    boolean contains(double x, double y) { return x >= left && x < right && y >= top && y < bottom; }
}
