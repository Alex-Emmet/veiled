package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.stream.Collectors;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Vector2d;

final class LetterStack {
    private final LetterRenderer renderer = new LetterRenderer();
    private final List<String> zOrder = new ArrayList<>();
    private final Map<String, Integer> scrollLines = new HashMap<>();
    private Map<String, LetterModel> models = Map.of();
    private List<LetterStackLayout.Placement> placements = List.of();
    private int lineHeight;

    void reconcile(List<LetterModel> incoming) {
        models = incoming.stream().collect(Collectors.toMap(LetterModel::id, model -> model));
        zOrder.removeIf(id -> !models.containsKey(id));
        scrollLines.keySet().retainAll(models.keySet());
        for (var model : incoming) if (!zOrder.contains(model.id())) zOrder.add(model.id());
    }

    void bringToFront(String id) {
        if (zOrder.remove(id)) zOrder.add(id);
    }

    boolean isFront(String id) { return !zOrder.isEmpty() && zOrder.getLast().equals(id); }

    boolean frontScrollable() { return !placements.isEmpty() && placements.getLast().letter().scrollable(); }

    void bringKindToFront(LetterKind kind) {
        models.values().stream().filter(model -> model.kind() == kind).findFirst().ifPresent(model -> bringToFront(model.id()));
    }

    void layout(UiRect area, Font font) {
        lineHeight = font.lineHeight;
        if (zOrder.isEmpty()) {
            placements = List.of();
            return;
        }
        var limits = LetterStackLayout.limits(zOrder.size(), area, lineHeight);
        var measured = new ArrayList<LetterMeasurement>();
        int frontHeight = area.height();
        for (int index = 0; index < zOrder.size(); index++) {
            var model = models.get(zOrder.get(index));
            boolean front = index == zOrder.size() - 1;
            var letter = LetterSizing.measure(model, font, limits.maxWidth(), front ? frontHeight : limits.maxHeight());
            measured.add(letter);
            if (!front) frontHeight -= LetterStackLayout.previewHeight(letter, lineHeight, limits.preview());
        }
        placements = LetterStackLayout.place(measured, area, lineHeight);
        for (var placed : placements) {
            scrollLines.compute(placed.model().id(), (id, scroll) -> placed.letter().scrollable()
                ? Math.clamp(scroll == null ? 0 : scroll, 0, maxScroll(placed)) : 0);
        }
    }

    private UiRect textBounds(LetterStackLayout.Placement placed) {
        var paper = placed.bounds();
        int inset = LetterStackLayout.TEXT_INSET;
        return new UiRect(paper.left() + inset, paper.top() + inset, paper.right() - inset, paper.bottom() - inset);
    }

    private UiRect visibleTextBounds(LetterStackLayout.Placement placed) {
        var text = textBounds(placed);
        int bottom = text.bottom();
        // Only complete lines are drawn, including at the lower edge of a scrolled front paper.
        bottom = text.top() + Math.max(0, (bottom - text.top()) / lineHeight) * lineHeight;
        return new UiRect(text.left(), text.top(), text.right(), bottom);
    }

    private int scroll(LetterStackLayout.Placement placed) {
        return placed == placements.getLast() ? scrollLines.getOrDefault(placed.model().id(), 0) : 0;
    }

    private int maxScroll(LetterStackLayout.Placement placed) {
        return Math.max(0, placed.letter().text().lines() - textBounds(placed).height() / lineHeight);
    }

    void extract(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY) {
        String hovered = exposedLetterAt(mouseX, mouseY);
        for (var placed : placements) {
            var paper = placed.bounds();
            float centerX = (paper.left() + paper.right()) / 2f;
            float centerY = (paper.top() + paper.bottom()) / 2f;
            graphics.pose().pushMatrix();
            graphics.pose().translate(centerX, centerY);
            graphics.pose().rotate(rotation(placed));
            graphics.pose().translate(-centerX, -centerY);
            renderer.extract(graphics, placed.model(), placed.bounds());
            if (placed.model().id().equals(hovered) && (!isFront(hovered) || actionAt(mouseX, mouseY) != null))
                graphics.outline(paper.left(), paper.top(), paper.width(), paper.height(), 0xFFCCAA66);
            var visible = visibleTextBounds(placed);
            var collector = graphics.textRenderer(GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_ONLY);
            for (var span : placed.letter().text().spans()) {
                int y = visible.top() + (span.line() - scroll(placed)) * lineHeight;
                if (y >= visible.top() && y + lineHeight <= visible.bottom()) collector.accept(visible.left() + span.x(), y, span.text());
            }
            graphics.pose().popMatrix();
        }
    }

    private float rotation(LetterStackLayout.Placement placed) {
        if (placed == placements.getLast()) return 0;
        var random = new Random(placed.model().id().hashCode());
        float degrees = 0.75f + random.nextFloat() * 1.75f;
        return (float) Math.toRadians(random.nextBoolean() ? degrees : -degrees);
    }

    LetterAction actionAt(double x, double y) {
        var placed = topmostAt(x, y);
        if (placed == null) return null;
        var point = localPoint(placed, x, y);
        x = point.x;
        y = point.y;
        var visible = visibleTextBounds(placed);
        if (!visible.contains(x, y)) return null;
        for (var span : placed.letter().text().spans()) {
            int top = visible.top() + (span.line() - scroll(placed)) * lineHeight;
            if (span.action() != null && new UiRect(visible.left() + span.x(), top,
                    visible.left() + span.x() + span.width(), top + lineHeight).contains(x, y)) return span.action();
        }
        return null;
    }

    private LetterStackLayout.Placement topmostAt(double x, double y) {
        for (var placed : placements.reversed()) {
            var point = localPoint(placed, x, y);
            if (placed.bounds().contains(point.x, point.y)) return placed;
        }
        return null;
    }

    private Vector2d localPoint(LetterStackLayout.Placement placed, double x, double y) {
        var paper = placed.bounds();
        double centerX = (paper.left() + paper.right()) / 2.0;
        double centerY = (paper.top() + paper.bottom()) / 2.0;
        double angle = rotation(placed);
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        return new Vector2d(centerX + cos * (x - centerX) + sin * (y - centerY),
            centerY - sin * (x - centerX) + cos * (y - centerY));
    }

    String exposedLetterAt(double x, double y) {
        var placed = topmostAt(x, y);
        return placed == null ? null : placed.model().id();
    }

    boolean scroll(double x, double y, double amount) {
        var front = topmostAt(x, y);
        if (front == null || front != placements.getLast() || !front.letter().scrollable()) return false;
        int current = scroll(front);
        int next = Math.clamp(current - (int) Math.signum(amount) * 3, 0, maxScroll(front));
        scrollLines.put(front.model().id(), next);
        return next != current;
    }
}
