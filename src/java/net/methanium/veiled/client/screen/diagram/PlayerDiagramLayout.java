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
    private static final int ARC_SAMPLES = 2880;
    private static final int ROOMY_WIDTH = 400;
    private static final int WIDE_TABLE_SEATS = 12;

    private PlayerDiagramLayout() {}

    // A roundness above 2 pushes the corner seats outward, so their names clear the table.
    private record Ring(double centerX, double centerY, double radiusX, double radiusY, double roundness) {
        DiagramPoint at(double clockwiseFromTop) {
            double x = Math.sin(clockwiseFromTop), y = Math.cos(clockwiseFromTop);
            return new DiagramPoint(centerX + Math.copySign(Math.pow(Math.abs(x), 2 / roundness), x) * radiusX,
                centerY - Math.copySign(Math.pow(Math.abs(y), 2 / roundness), y) * radiusY);
        }
        double angleAt(double distanceFromCenter) {
            return Math.asin(Math.pow(Math.min(0.95, distanceFromCenter / radiusX), roundness / 2));
        }
    }

    private static Ring ring(DiagramViewport viewport) {
        int width = Math.max(1, viewport.right() - viewport.left());
        double top = viewport.top() + NODE_ABOVE + 3;
        double bottom = viewport.bottom() - LABEL_BOTTOM - 2;
        double radiusY = Math.clamp((bottom - top) / 2, 8, MAX_RADIUS_Y);
        double edge = width >= ROOMY_WIDTH ? 38 : 28;
        double radiusX = Math.clamp(width / 2.0 - edge, 8, Math.min(MAX_RADIUS_X, Math.max(8, radiusY * MAX_ASPECT)));
        return new Ring((viewport.left() + viewport.right()) / 2.0, (top + bottom) / 2, radiusX, radiusY, width >= ROOMY_WIDTH ? 2.8 : 2);
    }

    // Depends only on the window and the fixed number of seats, so its content never moves during a match.
    public static UiRect table(DiagramViewport viewport, int seatCount) {
        var ring = ring(viewport);
        int radiusX = (int) Math.max(0, ring.radiusX() - (ring.roundness() == 2 ? 44 : seatCount <= WIDE_TABLE_SEATS ? 42 : 54));
        int radiusY = (int) Math.max(0, ring.radiusY() - (ring.roundness() == 2 ? 30 : ring.radiusY() < 110 ? 28 : 34));
        int centerX = (int) Math.round(ring.centerX()), centerY = (int) Math.round(ring.centerY()) + (ring.roundness() == 2 ? 4 : 2);
        return new UiRect(centerX - radiusX, centerY - radiusY, centerX + radiusX, centerY + radiusY);
    }

    // The largest useful rectangle inside the table's rounded outline.
    public static UiRect tableContent(UiRect table) {
        int insetX = (int) Math.round(table.width() * 0.13), insetY = (int) Math.round(table.height() * 0.11);
        return new UiRect(table.left() + insetX, table.top() + insetY, table.right() - insetX, table.bottom() - insetY);
    }

    /** Half the width that stays clear of the rim for a row between these heights. */
    public static int tableReach(UiRect table, int top, int bottom) {
        double centerY = (table.top() + table.bottom()) / 2.0;
        double dy = Math.max(Math.abs(top - centerY), Math.abs(bottom - centerY)) / (table.height() / 2.0 - DiagramTableRenderer.RIM_WIDTH);
        double rest = 1 - (0.35 * Math.pow(dy, 4) + 0.65 * dy * dy);
        if (rest <= 0) return 0;
        double dx = Math.sqrt((Math.sqrt(0.2025 + 2.2 * rest) - 0.45) / 1.1);
        return (int) Math.max(0, dx * (table.width() / 2.0 - DiagramTableRenderer.RIM_WIDTH) - 4);
    }

    // A negative self seat keeps seat zero first after the execution gap.
    static DiagramLayout calculate(DiagramViewport viewport, int seatCount, int executionSlotCount, int selfSeat) {
        var ring = ring(viewport);
        double slotRow = executionSlotCount == 0 ? 0 : executionSlotCount * SLOT_SIZE + (executionSlotCount - 1) * SLOT_GAP;
        double slotScale = slotRow == 0 ? 1 : Math.min(1, ring.radiusX() * 1.4 / slotRow);
        double gap = slotRow == 0 ? 0 : ring.angleAt(Math.max(MIN_LABEL_WIDTH, slotRow * slotScale) / 2 + 20);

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
            table(viewport, seatCount), List.copyOf(seats), List.copyOf(slots));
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
