package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.joml.Vector2d;

record LetterPose(float offsetY, float rotation) {
    void apply(GuiGraphicsExtractor graphics, UiRect paper) {
        float centerX = (paper.left() + paper.right()) / 2.0f;
        float centerY = (paper.top() + paper.bottom()) / 2.0f;
        graphics.pose().translate(0.0f, offsetY);
        graphics.pose().translate(centerX, centerY);
        graphics.pose().rotate(rotation);
        graphics.pose().translate(-centerX, -centerY);
    }

    Vector2d toLocal(UiRect paper, double x, double y) {
        y -= offsetY;
        double centerX = (paper.left() + paper.right()) / 2.0;
        double centerY = (paper.top() + paper.bottom()) / 2.0;
        double cos = Math.cos(rotation);
        double sin = Math.sin(rotation);
        double dx = x - centerX;
        double dy = y - centerY;
        return new Vector2d(centerX + cos * dx + sin * dy, centerY - sin * dx + cos * dy);
    }
}

final class LetterHoverAnimation {
    static final long DURATION_NANOS = 140_000_000L;

    private boolean initialized;
    private float from;
    private float target;
    private float value;
    private long startedNanos;

    float update(long nowNanos, boolean hovered) {
        if (!initialized) {
            initialized = true;
            startedNanos = nowNanos;
        }
        value = valueAt(nowNanos);
        float desired = hovered ? 1.0f : 0.0f;
        if (Float.compare(desired, target) != 0) {
            from = value;
            target = desired;
            startedNanos = nowNanos;
        }
        value = valueAt(nowNanos);
        return value;
    }

    float value() { return value; }

    private float valueAt(long nowNanos) {
        if (Float.compare(from, target) == 0) return target;
        double elapsed = nowNanos - startedNanos;
        float t = (float) Math.clamp(elapsed / DURATION_NANOS, 0.0, 1.0);
        float eased = t * t * (3.0f - 2.0f * t);
        return from + (target - from) * eased;
    }
}

final class EnvelopePose {
    private EnvelopePose() {}

    static float restingRotation(String id) {
        return (float) Math.toRadians((Math.floorMod(id.hashCode(), 5) - 2) * 0.5f);
    }

    static LetterPose animated(EnvelopeDockLayout.Placement placed, float progress) {
        String id = placed.model().id();
        float direction = Math.floorMod(id.hashCode() >>> 3, 2) == 0 ? 1.0f : -1.0f;
        float wiggle = (float) Math.sin(progress * Math.PI * 3) * (1 - progress) * 6.0f;
        float turn = (float) Math.toRadians(direction * (3.2f * progress + wiggle));
        float lift = Math.min(EnvelopeDockLayout.RAISE, Math.max(0, placed.restingBounds().top() - 2));
        return new LetterPose(-lift * progress, restingRotation(id) + turn);
    }
}
