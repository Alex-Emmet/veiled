package net.methanium.veiled.client.screen.diagram;

import java.util.ArrayList;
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
    static final int LABEL_ABOVE = 26;
    private static final int LABEL_BOTTOM = 27;
    private static final int MIN_LABEL_WIDTH = 52;
    private static final int LABELLED_PITCH = 40;
    private static final int UNLABELLED_PITCH = 32;
    private static final int MAX_RADIUS_X = 420;
    private static final int MAX_RADIUS_Y = 200;
    private static final double MAX_ASPECT = 2.3;
    private static final int ARC_SAMPLES = 2880;
    private static final int ROOMY_WIDTH = 400;

    private PlayerDiagramLayout() {}

    // A roundness above 2 pushes the corner seats outward, so they stay at the rim of the table.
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
        double top = viewport.top() + LABEL_ABOVE;
        double bottom = viewport.bottom() - LABEL_BOTTOM - 2;
        double radiusY = Math.clamp((bottom - top) / 2, 8, MAX_RADIUS_Y);
        double edge = width >= ROOMY_WIDTH ? 38 : 28;
        double radiusX = Math.clamp(width / 2.0 - edge, 8, Math.min(MAX_RADIUS_X, Math.max(8, radiusY * MAX_ASPECT)));
        return new Ring((viewport.left() + viewport.right()) / 2.0, (top + bottom) / 2, radiusX, radiusY, width >= ROOMY_WIDTH ? 2.8 : 2);
    }

    // Depends only on the window, so its content never moves during a match. Upper chairs stand behind the rim, lower ones in front.
    public static UiRect table(DiagramViewport viewport) {
        var ring = ring(viewport);
        int radiusX = (int) Math.max(0, ring.radiusX() - 21), centerX = (int) Math.round(ring.centerX());
        int top = (int) (ring.centerY() - ring.radiusY() + 10), bottom = (int) (ring.centerY() + ring.radiusY() - 17);
        return new UiRect(centerX - radiusX, top, centerX + radiusX, Math.max(top, bottom));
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

<<<<<<< Updated upstream
    // Matches the map for every viewer: the first and last seats flank the execution slots, and the order runs clockwise.
    static DiagramLayout calculate(DiagramViewport viewport, int seatCount, int executionSlotCount) {
=======
    /** The point where a ray from the table's center, clockwise from the top, meets the rim. */
    static DiagramPoint rim(UiRect table, double angle, int inset) {
        double dx = Math.sin(angle), dy = -Math.cos(angle);
        double x2 = Math.pow(dx / (table.width() / 2.0 - inset), 2), y2 = Math.pow(dy / (table.height() / 2.0 - inset), 2);
        double a = 0.55 * x2 * x2 + 0.35 * y2 * y2, b = 0.45 * x2 + 0.65 * y2;
        double reach = Math.sqrt((Math.sqrt(b * b + 4 * a) - b) / (2 * a));
        return new DiagramPoint((table.left() + table.right()) / 2.0 + dx * reach, (table.top() + table.bottom()) / 2.0 + dy * reach);
    }

    // A negative self seat keeps seat zero first after the execution gap.
    static DiagramLayout calculate(DiagramViewport viewport, int seatCount, int executionSlotCount, int selfSeat) {
>>>>>>> Stashed changes
        var ring = ring(viewport);
        double slotRow = executionSlotCount == 0 ? 0 : executionSlotCount * SLOT_SIZE + (executionSlotCount - 1) * SLOT_GAP;
        double slotScale = slotRow == 0 ? 1 : Math.min(1, ring.radiusX() * 1.4 / slotRow);
        double gap = slotRow == 0 ? 0 : ring.angleAt(Math.max(MIN_LABEL_WIDTH, slotRow * slotScale) / 2 + 20);

        var seats = new ArrayList<DiagramPoint>(seatCount);
        double pitch = arc(ring, gap, 2 * Math.PI - 2 * gap, seatCount, executionSlotCount == 0 ? seatCount : seatCount - 1, seats);

        double scale = Math.min(1, pitch / UNLABELLED_PITCH);
        var slots = new ArrayList<DiagramPoint>(executionSlotCount);
        double slotSize = SLOT_SIZE * slotScale;
        for (int index = 0; index < executionSlotCount; index++) slots.add(new DiagramPoint(
            ring.centerX() + (index - (executionSlotCount - 1) / 2.0) * (SLOT_SIZE + SLOT_GAP) * slotScale,
            viewport.top() + slotSize / 2));
        return new DiagramLayout(scale, slotScale, pitch >= LABELLED_PITCH, pitch, ring.centerX(), ring.centerY(),
            ring.centerY() - ring.radiusY() * 0.45, table(viewport), List.copyOf(seats), List.copyOf(slots));
    }

    // Adds evenly spaced points along the ellipse and returns their spacing.
    private static double arc(Ring ring, double start, double sweep, int count, int steps, List<DiagramPoint> points) {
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
            double target = steps == 0 ? distance[ARC_SAMPLES] / 2 : spacing * i;
            while (sample < ARC_SAMPLES && distance[sample] < target - 1.0e-6) sample++;
            points.add(ring.at(start + sweep * sample / ARC_SAMPLES));
        }
        return spacing;
    }
}

record DiagramPoint(double centerX, double centerY) {}

record DiagramLayout(double scale, double slotScale, boolean labelled, double pitch, double centerX, double centerY,
        double upperLine, UiRect table, List<DiagramPoint> seats, List<DiagramPoint> executionSlots) {
    /** Upper seats stand behind the table, with their names above them. */
    boolean upper(DiagramPoint seat) { return seat.centerY() < upperLine; }

    double angle(DiagramPoint seat) {
        return Math.atan2(seat.centerX() - (table.left() + table.right()) / 2.0, (table.top() + table.bottom()) / 2.0 - seat.centerY());
    }

    /** Moves the execution slots into an area on the table, in one or two rows. */
    DiagramLayout withBoard(UiRect area) {
        int count = executionSlots.size(), pitch = PlayerDiagramLayout.SLOT_SIZE + PlayerDiagramLayout.SLOT_GAP, columns = count;
        double size = boardScale(area, count, 1);
        if (boardScale(area, Math.ceilDiv(count, 2), 2) > size) {
            columns = Math.ceilDiv(count, 2);
            size = boardScale(area, columns, 2);
        }
        var slots = new ArrayList<DiagramPoint>(count);
        int rows = Math.ceilDiv(count, Math.max(1, columns));
        for (int index = 0; index < count; index++) slots.add(new DiagramPoint(
            (area.left() + area.right()) / 2.0 + (index % columns - (columns - 1) / 2.0) * pitch * size,
            (area.top() + area.bottom()) / 2.0 + (index / columns - (rows - 1) / 2.0) * pitch * size));
        return new DiagramLayout(scale, size, labelled, this.pitch, centerX, centerY, upperLine, table, seats, List.copyOf(slots));
    }
    private static double boardScale(UiRect area, int columns, int rows) {
        int pitch = PlayerDiagramLayout.SLOT_SIZE + PlayerDiagramLayout.SLOT_GAP, gap = PlayerDiagramLayout.SLOT_GAP;
        return Math.min(1, Math.min((double) area.width() / Math.max(1, columns * pitch - gap), (double) area.height() / (rows * pitch - gap)));
    }

    int scaledSize(double nativeSize) {
        return Math.max(1, (int) Math.round(nativeSize * scale));
    }
}
