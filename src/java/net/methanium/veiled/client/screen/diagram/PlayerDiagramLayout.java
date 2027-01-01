package net.methanium.veiled.client.screen.diagram;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.UiRect;

public final class PlayerDiagramLayout {
    static final int NODE_WIDTH = 24;
    static final int NODE_HEIGHT = 30;
    static final int FACE_SIZE = 16;
    static final int SLOT_SIZE = 24;
    static final int SLOT_GAP = 4;
    // Distances from a seat's anchor, which is the center of its face.
    static final int NODE_ABOVE = 15;
    static final int LABEL_TOP = 17;
    private static final int LABEL_BOTTOM = 27;
    private static final int MIN_LABEL_WIDTH = 52;
    private static final int LABELLED_PITCH = 40;
    private static final int UNLABELLED_PITCH = 32;
    private static final int MAX_RADIUS_X = 420;
    private static final int MAX_RADIUS_Y = 200;
    private static final double MAX_ASPECT = 2.15;
    private static final int ARC_SAMPLES = 1440;

    private PlayerDiagramLayout() {}

    private record Ring(double centerX, double centerY, double radiusX, double radiusY) {
        DiagramPoint at(double clockwiseFromTop) {
            return new DiagramPoint(centerX + Math.sin(clockwiseFromTop) * radiusX, centerY - Math.cos(clockwiseFromTop) * radiusY);
        }
    }

    private static Ring ring(DiagramViewport viewport) {
        int width = Math.max(1, viewport.right() - viewport.left());
        double top = viewport.top() + NODE_ABOVE + 3;
        double bottom = viewport.bottom() - LABEL_BOTTOM - 2;
        double radiusY = Math.clamp((bottom - top) / 2, 8, MAX_RADIUS_Y);
        double edge = width >= 400 ? 38 : 28;
        double radiusX = Math.clamp(width / 2.0 - edge, 8, Math.min(MAX_RADIUS_X, Math.max(8, radiusY * MAX_ASPECT)));
        return new Ring((viewport.left() + viewport.right()) / 2.0, (top + bottom) / 2, radiusX, radiusY);
    }

    // The table depends only on the viewport, so its content never moves when players join or leave.
    public static UiRect table(DiagramViewport viewport) {
        var ring = ring(viewport);
        int radiusX = (int) Math.max(0, ring.radiusX() - (viewport.right() - viewport.left() >= 400 ? 54 : 44));
        int radiusY = (int) Math.max(0, ring.radiusY() - (ring.radiusY() < 110 ? 30 : 38));
        int centerX = (int) Math.round(ring.centerX()), centerY = (int) Math.round(ring.centerY()) + 4;
        return new UiRect(centerX - radiusX, centerY - radiusY, centerX + radiusX, centerY + radiusY);
    }

    // The largest useful rectangle inside the table's rounded outline.
    public static UiRect tableContent(DiagramViewport viewport) {
        var table = table(viewport);
        int insetX = (int) Math.round(table.width() * 0.13), insetY = (int) Math.round(table.height() * 0.11);
        return new UiRect(table.left() + insetX, table.top() + insetY, table.right() - insetX, table.bottom() - insetY);
    }

    // A negative self seat keeps seat zero first after the execution gap.
    static DiagramLayout calculate(DiagramViewport viewport, int seatCount, int executionSlotCount, int selfSeat) {
        var ring = ring(viewport);
        double slotRow = executionSlotCount == 0 ? 0 : executionSlotCount * SLOT_SIZE + (executionSlotCount - 1) * SLOT_GAP;
        double slotScale = slotRow == 0 ? 1 : Math.min(1, ring.radiusX() * 1.4 / slotRow);
        double gap = slotRow == 0 ? 0 : Math.asin(Math.min(0.95, (Math.max(MIN_LABEL_WIDTH, slotRow * slotScale) / 2 + 20) / ring.radiusX()));

        var seats = new ArrayList<DiagramPoint>(seatCount);
        double pitch;
        if (selfSeat < 0 || selfSeat >= seatCount || executionSlotCount == 0) {
            double start = executionSlotCount == 0 ? selfSeat < 0 ? 0 : Math.PI : gap;
            double sweep = 2 * Math.PI - 2 * gap;
            int steps = executionSlotCount == 0 ? seatCount : seatCount - 1;
            pitch = arc(ring, start, sweep, seatCount, steps, 0, seats);
            if (executionSlotCount == 0 && selfSeat >= 0) Collections.rotate(seats, selfSeat);
        } else {
            // The viewer sits at the bottom. Everyone else continues clockwise up the left side, across the gap and down the right.
            int left = seatCount / 2, right = seatCount - 1 - left;
            var ordered = new ArrayList<DiagramPoint>(seatCount);
            ordered.add(ring.at(Math.PI));
            pitch = arc(ring, Math.PI, Math.PI - gap, left, left, 1, ordered);
            if (right > 0) pitch = Math.min(pitch, arc(ring, gap, Math.PI - gap, right, right, 0, ordered));
            Collections.rotate(ordered, selfSeat);
            seats.addAll(ordered);
        }

        double scale = Math.min(1, pitch / UNLABELLED_PITCH);
        var slots = new ArrayList<DiagramPoint>(executionSlotCount);
        double slotSize = SLOT_SIZE * slotScale;
        for (int index = 0; index < executionSlotCount; index++) slots.add(new DiagramPoint(
            ring.centerX() + (index - (executionSlotCount - 1) / 2.0) * (SLOT_SIZE + SLOT_GAP) * slotScale,
            viewport.top() + slotSize / 2));
        return new DiagramLayout(scale, slotScale, pitch >= LABELLED_PITCH, pitch, ring.centerX(), ring.centerY(),
            table(viewport), List.copyOf(seats), List.copyOf(slots));
    }

    // Adds evenly spaced points along the ellipse and returns their spacing.
    private static double arc(Ring ring, double start, double sweep, int count, int steps, int first, List<DiagramPoint> points) {
        if (count == 0) return Double.MAX_VALUE;
        var distance = new double[ARC_SAMPLES + 1];
        var previous = ring.at(start);
        for (int i = 1; i <= ARC_SAMPLES; i++) {
            var next = ring.at(start + sweep * i / ARC_SAMPLES);
            distance[i] = distance[i - 1] + Math.hypot(next.centerX() - previous.centerX(), next.centerY() - previous.centerY());
            previous = next;
        }

        double spacing = steps == 0 ? Double.MAX_VALUE : distance[ARC_SAMPLES] / steps;
        for (int i = 0, sample = 0; i < count; i++) {
            double target = steps == 0 ? distance[ARC_SAMPLES] / 2 : spacing * (i + first);
            while (sample < ARC_SAMPLES && distance[sample] < target - 1.0e-6) sample++;
            points.add(ring.at(start + sweep * sample / ARC_SAMPLES));
        }
        return spacing;
    }
}

record DiagramPoint(double centerX, double centerY) {}

record DiagramLayout(double scale, double slotScale, boolean labelled, double pitch, double centerX, double centerY,
        UiRect table, List<DiagramPoint> seats, List<DiagramPoint> executionSlots) {
    int scaledSize(double nativeSize) {
        return Math.max(1, (int) Math.round(nativeSize * scale));
    }
}
