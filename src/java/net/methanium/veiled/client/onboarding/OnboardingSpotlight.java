package net.methanium.veiled.client.onboarding;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class OnboardingSpotlight {
    private OnboardingSpotlight() {}

    static void mask(GuiGraphicsExtractor graphics, List<UiRect> holes) {
        var pieces = new ArrayList<UiRect>();
        pieces.add(new UiRect(0, 0, graphics.guiWidth(), graphics.guiHeight()));
        for (var hole : holes) {
            var next = new ArrayList<UiRect>();
            for (var piece : pieces) subtract(piece, hole, next);
            pieces = next;
        }
        for (var piece : pieces) graphics.fill(piece.left(), piece.top(), piece.right(), piece.bottom(), 0x88000000);
        for (var hole : holes) outline(graphics, new UiRect(hole.left() - 2, hole.top() - 2, hole.right() + 2, hole.bottom() + 2));
    }

    static void outline(GuiGraphicsExtractor graphics, UiRect bounds) {
        if (bounds == null || bounds.width() < 2 || bounds.height() < 2) return;
        graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.top() + 2, 0xFFFFFF80);
        graphics.fill(bounds.left(), bounds.bottom() - 2, bounds.right(), bounds.bottom(), 0xFFFFFF80);
        graphics.fill(bounds.left(), bounds.top(), bounds.left() + 2, bounds.bottom(), 0xFFFFFF80);
        graphics.fill(bounds.right() - 2, bounds.top(), bounds.right(), bounds.bottom(), 0xFFFFFF80);
    }

    private static void subtract(UiRect piece, UiRect hole, List<UiRect> out) {
        int left = Math.max(piece.left(), hole.left()), top = Math.max(piece.top(), hole.top());
        int right = Math.min(piece.right(), hole.right()), bottom = Math.min(piece.bottom(), hole.bottom());
        if (left >= right || top >= bottom) { out.add(piece); return; }
        add(out, piece.left(), piece.top(), piece.right(), top);
        add(out, piece.left(), bottom, piece.right(), piece.bottom());
        add(out, piece.left(), top, left, bottom);
        add(out, right, top, piece.right(), bottom);
    }

    private static void add(List<UiRect> out, int left, int top, int right, int bottom) {
        if (left < right && top < bottom) out.add(new UiRect(left, top, right, bottom));
    }
}
