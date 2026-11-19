package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Vector2d;

final class LetterStack {
    private static final float HOVER_LIFT = 4.0f;
    private static final float HOVER_TURN = (float) Math.toRadians(1.25);
    private final LetterRenderer renderer = new LetterRenderer();
    private final List<String> zOrder = new ArrayList<>();
    private final ClientLetterPresentationStore presentation;
    private final Map<String, LetterHoverAnimation> hoverAnimations = new HashMap<>();
    private final Map<String,Float> restingRotations=new HashMap<>();
    private final Map<String,LetterPose> poses=new HashMap<>();
    private final LongSupplier nanoTime;
    private Map<String, LetterModel> models = Map.of();
    private List<LetterStackLayout.Placement> placements = List.of();
    private int lineHeight;

    LetterStack(ClientLetterPresentationStore presentation) { this(presentation, System::nanoTime); }

    LetterStack(ClientLetterPresentationStore presentation, LongSupplier nanoTime) {
        this.presentation = presentation;
        this.nanoTime = nanoTime;
    }

    List<String> selectionOrder() { return List.copyOf(zOrder); }

    void reconcile(List<LetterModel> incoming) {
        models = incoming.stream().collect(Collectors.toMap(LetterModel::id, model -> model));
        var order = presentation.reconcileOpenOrder(incoming.stream().map(LetterModel::id).toList());
        zOrder.clear();
        zOrder.addAll(order);
        hoverAnimations.keySet().retainAll(models.keySet());
        restingRotations.keySet().retainAll(models.keySet());
        poses.clear();
        for (var model : incoming) {
            hoverAnimations.computeIfAbsent(model.id(), ignored -> new LetterHoverAnimation());
            restingRotations.computeIfAbsent(model.id(),id -> {
                var random=new Random(id.hashCode());
                float degrees=0.75f+random.nextFloat()*1.75f;
                return (float)Math.toRadians(random.nextBoolean()?degrees:-degrees);
            });
        }
    }

    void bringToFront(String id) {
        if (!zOrder.remove(id)) return;
        zOrder.add(id);
        poses.clear();
        presentation.bringOpenToFront(id);
    }

    boolean isFront(String id) { return !zOrder.isEmpty() && zOrder.getLast().equals(id); }

    boolean frontScrollable() { return !placements.isEmpty() && placements.getLast().letter().scrollable(); }

    void bringKindToFront(LetterKind kind) {
        models.values().stream().filter(model -> model.kind() == kind).findFirst().ifPresent(model -> bringToFront(model.id()));
    }

    void layout(UiRect area, Font font) {
        poses.clear();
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
            var letter = presentation.layouts.measure(model, font, limits.maxWidth(), front ? frontHeight : limits.maxHeight());
            measured.add(letter);
            if (!front) frontHeight -= LetterStackLayout.previewHeight(letter, lineHeight, limits.preview());
        }
        placements = LetterStackLayout.place(measured, area, lineHeight);
        for (var placed : placements) {
            var state = presentation.state(placed.model().id());
            state.scrollLine = placed.letter().scrollable() ? Math.clamp(state.scrollLine, 0, maxScroll(placed)) : 0;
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
        return placed == placements.getLast() ? presentation.state(placed.model().id()).scrollLine : 0;
    }

    private int maxScroll(LetterStackLayout.Placement placed) {
        return Math.max(0, placed.letter().text().lines() - textBounds(placed).height() / lineHeight);
    }

    void extract(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY) {
        updateHover(mouseX, mouseY);
        var exposed = topmostAt(mouseX, mouseY);
        for (var placed : placements) {
            var paper = placed.bounds();
            var pose = pose(placed);
            graphics.pose().pushMatrix();
            pose.apply(graphics, paper);
            renderer.extract(graphics, placed.model(), paper, closeHovered(placed, mouseX, mouseY));
            var visible = visibleTextBounds(placed);
            var collector = graphics.textRenderer(placed == exposed
                ? GuiGraphicsExtractor.HoveredTextEffects.TOOLTIP_ONLY : GuiGraphicsExtractor.HoveredTextEffects.NONE);
            boolean renderedText = false;
            for (var span : placed.letter().text().spans()) {
                int y = visible.top() + (span.line() - scroll(placed)) * lineHeight;
                if (y < visible.top() || y + lineHeight > visible.bottom()) continue;
                collector.accept(visible.left() + span.x(), y, span.text());
                if (placed == placements.getLast() && span.action() instanceof LetterAction.OpenTerm term)
                    ClientLetterInbox.renderedTerm(placed.model(), term.termId());
                renderedText = true;
            }
            if (placed == placements.getLast() && renderedText) presentation.markRead(placed.model());
            graphics.pose().popMatrix();
        }
    }

    private float restRotation(LetterStackLayout.Placement placed) {
        if (placed == placements.getLast()) return 0;
        return restingRotations.get(placed.model().id());
    }

    private LetterPose pose(LetterStackLayout.Placement placed) {
        return poses.computeIfAbsent(placed.model().id(),ignored -> {
        var animation = hoverAnimations.get(placed.model().id());
        float progress = animation == null ? 0.0f : animation.value();
        float direction = (placed.model().id().hashCode() & 1) == 0 ? 1.0f : -1.0f;
        return new LetterPose(-HOVER_LIFT * progress, restRotation(placed) + direction * HOVER_TURN * progress);
        });
    }

    private LetterStackLayout.Placement topmostRestingAt(double x, double y) {
        for (var placed : placements.reversed()) {
            var point = new LetterPose(0.0f, restRotation(placed)).toLocal(placed.bounds(), x, y);
            if (placed.bounds().contains(point.x, point.y)) return placed;
        }
        return null;
    }

    void updateHover(double mouseX, double mouseY) {
        poses.clear();
        // Resting geometry owns hover so the lift cannot move the paper out of its own target.
        var hovered = topmostRestingAt(mouseX, mouseY);
        long now = nanoTime.getAsLong();
        for (var placed : placements) {
            hoverAnimations.get(placed.model().id()).update(now, placed == hovered);
        }
    }

    private UiRect spanBounds(LetterStackLayout.Placement placed, LetterTextLayout.PositionedSpan span) {
        var visible = visibleTextBounds(placed);
        int top = visible.top() + (span.line() - scroll(placed)) * lineHeight;
        return new UiRect(visible.left() + span.x(), top, visible.left() + span.x() + span.width(), top + lineHeight);
    }

    LetterAction actionAt(double x, double y) {
        var placed = topmostAt(x, y);
        if (placed == null) return null;
        var span = actionSpanAt(placed, x, y);
        return span == null ? null : span.action();
    }

    List<UiRect> ownRoleLinkBounds(String roleId) {
        if (placements.isEmpty() || roleId == null) return List.of();
        var placed = placements.getLast();
        if (placed.model().kind() != LetterKind.ROLE) return List.of();
        var visible = visibleTextBounds(placed);
        var result = new ArrayList<UiRect>();
        var currentPose = pose(placed);
        for (var span : placed.letter().text().spans()) {
            if (!(span.action() instanceof LetterAction.OpenRole role) || !roleId.equals(role.roleId())) continue;
            var bounds = spanBounds(placed, span);
            if (bounds.top() < visible.top() || bounds.bottom() > visible.bottom()) continue;
            double cx = (placed.bounds().left() + placed.bounds().right()) / 2.0;
            double cy = (placed.bounds().top() + placed.bounds().bottom()) / 2.0;
            double cos = Math.cos(currentPose.rotation()), sin = Math.sin(currentPose.rotation());
            double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;
            for (int x : new int[] { bounds.left(), bounds.right() }) for (int y : new int[] { bounds.top(), bounds.bottom() }) {
                double px = cx + cos * (x - cx) - sin * (y - cy);
                double py = cy + sin * (x - cx) + cos * (y - cy) + currentPose.offsetY();
                minX = Math.min(minX, px); maxX = Math.max(maxX, px);
                minY = Math.min(minY, py); maxY = Math.max(maxY, py);
            }
            result.add(new UiRect((int) Math.floor(minX), (int) Math.floor(minY),
                (int) Math.ceil(maxX), (int) Math.ceil(maxY)));
        }
        return List.copyOf(result);
    }

    private LetterTextLayout.PositionedSpan actionSpanAt(LetterStackLayout.Placement placed, double x, double y) {
        var point = localPoint(placed, x, y);
        var visible = visibleTextBounds(placed);
        if (!visible.contains(point.x, point.y)) return null;
        for (var span : placed.letter().text().spans()) {
            if (span.action() != null && spanBounds(placed, span).contains(point.x, point.y)) return span;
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
        return pose(placed).toLocal(placed.bounds(), x, y);
    }

    record Hit(String letterId, LetterAction action) {}

    private boolean closeHovered(LetterStackLayout.Placement placed, double x, double y) {
        if (placed != topmostAt(x, y)) return false;
        var point = localPoint(placed, x, y);
        var paper = placed.bounds();
        return new UiRect(paper.right() - 16, paper.top(), paper.right(), paper.top() + 16).contains(point.x, point.y);
    }

    String closeAt(double x, double y) {
        var placed = topmostAt(x, y);
        return placed != null && closeHovered(placed, x, y) ? placed.model().id() : null;
    }

    Hit hitAt(double x, double y) {
        var placed = topmostAt(x, y);
        if (placed == null) return null;
        var span = actionSpanAt(placed, x, y);
        return new Hit(placed.model().id(), span == null ? null : span.action());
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
        presentation.state(front.model().id()).scrollLine = next;
        return next != current;
    }
}
