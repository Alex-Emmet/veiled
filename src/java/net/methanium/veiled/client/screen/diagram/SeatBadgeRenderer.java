package net.methanium.veiled.client.screen.diagram;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/** Draws what is known beside a chair and the viewer's actions on the table in front of it. */
final class SeatBadgeRenderer {
    private static final int BADGE_SIZE = 18, BACKGROUND_SIZE = 24, ROWS = 3, COLUMNS = 2;
    private static final int STEP = 19, LEAST_STEP = 10, CLEARANCE = 10;
    private static final double WALK = 0.01;

    private record Place(DiagramPoint point, int count) {}
    private final Map<Place, List<DiagramPoint>> places = new HashMap<>();
    private DiagramLayout layout;

    /** Badges overlap by three pixels of their art. New art may use the whole 18 pixels. */
    void known(GuiGraphicsExtractor graphics, Font font, DiagramLayout layout, DiagramPoint point, List<DiagramBadge> badges) {
        int side = point.centerX() >= layout.centerX() ? 1 : -1, size = layout.scaledSize(BADGE_SIZE);
        int shown = badges.size() > ROWS * COLUMNS ? ROWS * COLUMNS - 1 : badges.size();
        for (int index = 0; index <= shown && index < badges.size(); index++) {
            double x = point.centerX() + side * (20 + 10 * (index / ROWS)) * layout.scale();
            double y = point.centerY() + 9 * (index % ROWS - 1) * layout.scale();
            if (index < shown) blit(graphics, badges.get(index).texture(), x, y, size, BADGE_SIZE);
            else {
                var more = Component.literal("+" + (badges.size() - shown));
                graphics.text(font, more, (int) Math.round(x) - font.width(more) / 2, (int) Math.round(y) - 3, 0xFFF3E3C3, true);
            }
        }
    }

    void actions(GuiGraphicsExtractor graphics, Font font, DiagramLayout layout, DiagramPoint point, boolean seated, List<SeatAction> actions) {
        if (actions.isEmpty()) return;
        if (this.layout != layout) {
            places.clear();
            this.layout = layout;
        }

        var centers = seated ? places.computeIfAbsent(new Place(point, actions.size()), this::place) : besideSlot(layout, point, actions.size());
        int size = layout.scaledSize(BADGE_SIZE), background = layout.scaledSize(BACKGROUND_SIZE);
        for (boolean open : new boolean[] {false, true}) for (int index = 0; index < actions.size(); index++) {
            var action = actions.get(index);
            if (open != (action.look() == SeatAction.Look.SAVED_OPEN || action.look() == SeatAction.Look.DRAFT_OPEN)) continue;
            var center = centers.get(index);
            blit(graphics, action.look().background, center.centerX(), center.centerY(), background, BACKGROUND_SIZE);
            if (action.number() == 0) blit(graphics, action.icon(), center.centerX(), center.centerY(), size, BADGE_SIZE);
            else {
                var number = Component.literal(Integer.toString(action.number())).withStyle(net.minecraft.ChatFormatting.BOLD);
                graphics.text(font, number, (int) Math.round(center.centerX()) - font.width(number) / 2 + 1, (int) Math.round(center.centerY()) - 4, 0xFFF3E3C3, true);
            }
        }
    }

    private static List<DiagramPoint> besideSlot(DiagramLayout layout, DiagramPoint point, int count) {
        double edge = PlayerDiagramLayout.SLOT_SIZE * layout.slotScale() / 2;
        var centers = new ArrayList<DiagramPoint>();
        for (int index = 0; index < count; index++) centers.add(new DiagramPoint(point.centerX() + edge + index * LEAST_STEP, point.centerY() + edge));
        return centers;
    }

    /** Slides along the rim until no face or execution slot is covered. Upper seats move away from the slots first. */
    private List<DiagramPoint> place(Place place) {
        boolean upper = layout.upper(place.point()), right = place.point().centerX() > layout.centerX();
        int outward = upper == right ? 1 : -1, inset = upper ? 0 : 2;
        double step = place.count() == 1 ? 0 : Math.clamp((layout.pitch() - 22) / (place.count() - 1), LEAST_STEP, STEP) * layout.scale();

        List<DiagramPoint> best = List.of();
        double least = Double.MAX_VALUE;
        for (int attempt = 0; attempt <= 60 && least > 0; attempt++) {
            double slide = (attempt + 1) / 2 * (attempt % 2 == 1 ? outward : -outward);
            var centers = new ArrayList<DiagramPoint>();
            for (int index = 0; index < place.count(); index++)
                centers.add(walk(layout.angle(place.point()), slide + (index - (place.count() - 1) / 2.0) * step, inset));
            double covered = centers.stream().mapToDouble(this::covered).sum();
            if (covered >= least) continue;
            least = covered;
            best = centers;
        }

        double width = spread(best, DiagramPoint::centerX), height = spread(best, DiagramPoint::centerY);
        return best.stream().sorted(Comparator.comparingDouble(width >= height ? DiagramPoint::centerX : DiagramPoint::centerY)).toList();
    }
    private static double spread(List<DiagramPoint> points, java.util.function.ToDoubleFunction<DiagramPoint> axis) {
        var range = points.stream().mapToDouble(axis).summaryStatistics();
        return range.getMax() - range.getMin();
    }

    private DiagramPoint walk(double angle, double distance, int inset) {
        var point = PlayerDiagramLayout.rim(layout.table(), angle, inset);
        for (double left = Math.abs(distance); left > 0.5; ) {
            angle += Math.copySign(WALK, distance);
            var next = PlayerDiagramLayout.rim(layout.table(), angle, inset);
            left -= Math.hypot(next.centerX() - point.centerX(), next.centerY() - point.centerY());
            point = next;
        }
        return point;
    }

    private double covered(DiagramPoint center) {
        double half = (PlayerDiagramLayout.FACE_SIZE / 2.0 - 2) * layout.scale(), covered = 0;
        for (var seat : layout.seats()) covered += covered(center, new UiRect((int) (seat.centerX() - half), (int) (seat.centerY() - half),
            (int) (seat.centerX() + half), (int) (seat.centerY() + half)));
        for (var slot : layout.executionSlots()) covered += covered(center, new UiRect((int) slot.centerX() - 26, (int) slot.centerY() - 12,
            (int) slot.centerX() + 26, (int) slot.centerY() + 22));
        return covered;
    }
    private double covered(DiagramPoint center, UiRect rect) {
        double dx = Math.max(0, Math.max(rect.left() - center.centerX(), center.centerX() - rect.right()));
        double dy = Math.max(0, Math.max(rect.top() - center.centerY(), center.centerY() - rect.bottom()));
        return Math.max(0, CLEARANCE * layout.scale() - Math.hypot(dx, dy));
    }

    private static void blit(GuiGraphicsExtractor graphics, Identifier texture, double x, double y, int size, int source) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, texture, (int) Math.round(x - size / 2.0), (int) Math.round(y - size / 2.0), 0, 0,
            size, size, source, source, source, source, 0xFFFFFFFF);
    }
}
