package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.screen.inventory.HotbarInventoryScreen;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.world.entity.HumanoidArm;

final class EnvelopeDockLayout {
    static final int REST_VISIBLE = 40;
    static final int RAISE = 40;
    static final int SCREEN_MARGIN = 8;
    static final int HOTBAR_GAP = 8;
    static final int PREFERRED_STEP = 40;
    static final int MIN_STEP = 32;

    record Placement(LetterModel model, UiRect restingBounds) {}
    record Layout(List<Placement> placements, UiRect clip, int firstVisible, int total, int horizontalStep, boolean aboveHotbar) {
        boolean compact() { return total > 0 && placements.isEmpty(); }
    }

    private EnvelopeDockLayout() {}

    static Layout calculate(List<LetterModel> closed, int screenWidth, int screenHeight, HumanoidArm mainArm, int firstVisible) {
        int count = closed.size();
        if (count == 0) return new Layout(List.of(), new UiRect(0, 0, screenWidth, screenHeight), 0, 0, PREFERRED_STEP, false);
        var chrome = HotbarInventoryScreen.chromeBounds(screenWidth, screenHeight, mainArm);
        int leftEnd = chrome.left() - HOTBAR_GAP;
        int rightStart = chrome.right() + HOTBAR_GAP;
        int rightSpace = Math.max(0, screenWidth - SCREEN_MARGIN - rightStart);
        int leftSpace = Math.max(0, leftEnd - SCREEN_MARGIN);
        boolean useRight = rightSpace >= EnvelopeRenderer.WIDTH;
        boolean useLeft = !useRight && leftSpace >= EnvelopeRenderer.WIDTH;
        boolean aboveHotbar = !useRight && !useLeft;
        int available = aboveHotbar ? screenWidth - SCREEN_MARGIN * 2 : useRight ? rightSpace : leftSpace;
        if (available < EnvelopeRenderer.WIDTH) {
            return new Layout(List.of(), new UiRect(0, 0, screenWidth, screenHeight), 0, count, MIN_STEP, aboveHotbar);
        }
        int visible = Math.min(count, 1 + (available - EnvelopeRenderer.WIDTH) / MIN_STEP);
        int start = Math.clamp(firstVisible, 0, count - visible);
        int step = visible == 1 ? PREFERRED_STEP
            : Math.clamp((available - EnvelopeRenderer.WIDTH) / (visible - 1), MIN_STEP, PREFERRED_STEP);
        int occupied = EnvelopeRenderer.WIDTH + (visible - 1) * step;
        int left = useRight ? rightStart : useLeft ? leftEnd - occupied : screenWidth - SCREEN_MARGIN - occupied;
        int clipBottom = Math.max(0, aboveHotbar ? chrome.top() : screenHeight);
        int restingY = clipBottom - REST_VISIBLE;
        var placements = new ArrayList<Placement>();
        for (int index = 0; index < visible; index++) {
            int x = left + index * step;
            placements.add(new Placement(closed.get(start + index),
                new UiRect(x, restingY, x + EnvelopeRenderer.WIDTH, restingY + EnvelopeRenderer.HEIGHT)));
        }
        return new Layout(List.copyOf(placements), new UiRect(0, 0, screenWidth, clipBottom), start, count, step, aboveHotbar);
    }
}
