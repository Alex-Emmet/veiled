package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.LongSupplier;
import java.util.stream.Collectors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.world.entity.HumanoidArm;

final class EnvelopeDock {
    private final EnvelopeRenderer renderer = new EnvelopeRenderer();
    private final ClientLetterPresentationStore presentation;
    private final LongSupplier nanoTime;
    private final Map<String, LetterHoverAnimation> animations = new HashMap<>();
    private EnvelopeDockLayout.Layout layout;
    private List<LetterModel> closedModels = List.of();
    private int screenWidth;
    private int screenHeight;
    private HumanoidArm mainArm;
    private String hoveredId;
    private int firstVisible;
    private boolean scrollBlocked;

    EnvelopeDock(ClientLetterPresentationStore presentation) { this(presentation, System::nanoTime); }

    EnvelopeDock(ClientLetterPresentationStore presentation, LongSupplier nanoTime) {
        this.presentation = presentation;
        this.nanoTime = nanoTime;
    }

    void reconcile(List<LetterModel> closed, int width, int height, HumanoidArm arm) {
        if (layout == null) firstVisible = presentation.firstEnvelope;
        scrollBlocked = false;
        closedModels = List.copyOf(closed);
        screenWidth = width;
        screenHeight = height;
        mainArm = arm;
        var ids = closed.stream().map(LetterModel::id).collect(Collectors.toSet());
        animations.keySet().retainAll(ids);
        for (var model : closed) animations.computeIfAbsent(model.id(), ignored -> new LetterHoverAnimation());
        if (!ids.contains(hoveredId)) hoveredId = null;
        layout = EnvelopeDockLayout.calculate(closed, width, height, arm, firstVisible);
        firstVisible = layout.firstVisible();
        int visible = layout.placements().size();
        if (visible > 0 && !keepsPinsVisible(firstVisible, visible)) {
            int minimum = 0;
            int maximum = closed.size() - visible;
            for (int index = 0; index < closed.size(); index++) {
                if (!presentation.state(closed.get(index).id()).pinned) continue;
                minimum = Math.max(minimum, index - visible + 1);
                maximum = Math.min(maximum, index);
            }
            if (minimum <= maximum) {
                firstVisible = Math.clamp(firstVisible, minimum, maximum);
                layout = EnvelopeDockLayout.calculate(closed, width, height, arm, firstVisible);
            }
        }
        presentation.firstEnvelope = firstVisible;
    }

    void updateMainArm(HumanoidArm arm) {
        if (mainArm != arm) reconcile(closedModels, screenWidth, screenHeight, arm);
    }

    private LetterPose pose(EnvelopeDockLayout.Placement placed) {
        return EnvelopePose.animated(placed, animations.get(placed.model().id()).value());
    }

    private boolean insideRestingTrigger(EnvelopeDockLayout.Placement placed, double x, double y) {
        if (!layout.clip().contains(x, y)) return false;
        var rest = placed.restingBounds();
        var point = new LetterPose(0, EnvelopePose.restingRotation(placed.model().id())).toLocal(rest, x, y);
        return new UiRect(rest.left(), rest.top(), rest.right(), rest.top() + EnvelopeDockLayout.REST_VISIBLE)
            .contains(point.x, point.y);
    }

    private EnvelopeDockLayout.Placement visibleAt(double x, double y) {
        if (layout == null || !layout.clip().contains(x, y)) return null;
        for (var placed : layout.placements().reversed()) {
            var point = pose(placed).toLocal(placed.restingBounds(), x, y);
            if (placed.restingBounds().contains(point.x, point.y)) return placed;
        }
        return null;
    }

    void updateHover(double x, double y) {
        if (layout == null) return;
        var visible = visibleAt(x, y);
        String candidate = visible == null ? null : visible.model().id();
        if (candidate == null && hoveredId != null) {
            for (var placed : layout.placements()) {
                if (placed.model().id().equals(hoveredId) && !presentation.state(hoveredId).pinned
                        && insideRestingTrigger(placed, x, y)) {
                    candidate = hoveredId;
                    break;
                }
            }
        }
        if (candidate == null) {
            for (var placed : layout.placements().reversed()) {
                if (!presentation.state(placed.model().id()).pinned && insideRestingTrigger(placed, x, y)) {
                    candidate = placed.model().id();
                    break;
                }
            }
        }
        hoveredId = candidate;
        long now = nanoTime.getAsLong();
        // Include off-viewport pins so scrolling never discards or freezes their raised state.
        for (var model : closedModels) {
            animations.get(model.id()).update(now, presentation.state(model.id()).pinned || Objects.equals(model.id(), hoveredId));
        }
    }

    void extract(GuiGraphicsExtractor graphics) {
        if (layout == null) return;
        var clip = layout.clip();
        graphics.enableScissor(clip.left(), clip.top(), clip.right(), clip.bottom());
        for (var placed : layout.placements()) {
            String id = placed.model().id();
            graphics.pose().pushMatrix();
            pose(placed).apply(graphics, placed.restingBounds());
            renderer.extract(graphics, placed.model(), placed.restingBounds(), Objects.equals(id, hoveredId), presentation.state(id).unread);
            graphics.pose().popMatrix();
        }
        graphics.disableScissor();
    }

    String clickableAt(double x, double y) {
        var placed = visibleAt(x, y);
        return placed == null ? null : placed.model().id();
    }

    void togglePin(String id) {
        scrollBlocked = false;
        presentation.state(id).togglePin();
        if (!presentation.state(id).pinned) return;
        int index = -1;
        for (int i = 0; i < closedModels.size(); i++) {
            if (closedModels.get(i).id().equals(id)) index = i;
        }
        if (layout != null && index >= 0) {
            int visible = layout.placements().size();
            firstVisible = Math.clamp(firstVisible, Math.max(0, index - visible + 1), index);
            reconcile(closedModels, screenWidth, screenHeight, mainArm);
        }
    }

    boolean insideDock(double x, double y) {
        if (layout == null || !layout.clip().contains(x, y)) return false;
        if (visibleAt(x, y) != null) return true;
        return layout.placements().stream().anyMatch(placed -> insideRestingTrigger(placed, x, y));
    }

    boolean overflowing() { return layout != null && layout.total() > layout.placements().size(); }

    boolean needsCompactAccess() {
        return layout != null && (layout.compact() || !keepsPinsVisible(firstVisible, layout.placements().size()));
    }

    boolean scrollBlocked() { return scrollBlocked; }

    private boolean keepsPinsVisible(int candidateFirst, int visibleCount) {
        for (int index = 0; index < closedModels.size(); index++) {
            if (presentation.state(closedModels.get(index).id()).pinned
                    && (index < candidateFirst || index >= candidateFirst + visibleCount)) return false;
        }
        return true;
    }

    boolean scroll(double x, double y, double amount) {
        if (!insideDock(x, y) || !overflowing() || amount == 0) return false;
        int visible = layout.placements().size();
        int candidate = Math.clamp(firstVisible + (amount > 0 ? -1 : 1), 0, layout.total() - visible);
        scrollBlocked = candidate != firstVisible && !keepsPinsVisible(candidate, visible);
        if (candidate == firstVisible || scrollBlocked) return true;
        firstVisible = candidate;
        reconcile(closedModels, screenWidth, screenHeight, mainArm);
        return true;
    }
}
