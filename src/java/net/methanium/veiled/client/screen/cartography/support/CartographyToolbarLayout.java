package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

public record CartographyToolbarLayout(
        UiRect back,
        UiRect undo,
        UiRect redo,
        UiRect fitOrMore,
        UiRect saveDraft,
        UiRect publish,
        UiRect localDrafts,
        boolean overflow
) {
    public static CartographyToolbarLayout calculate(int width, boolean hasDrafts) {
        int controlWidth = Math.max(20, Math.min(44, (width - 194) / 4));
        UiRect back = rect(6, controlWidth);
        UiRect undo = rect(10 + controlWidth, controlWidth);
        UiRect redo = rect(14 + controlWidth * 2, controlWidth);
        UiRect fit = rect(18 + controlWidth * 3, controlWidth);
        UiRect saveDraft = rect(width - 174, 88);
        UiRect publish = rect(width - 82, 76);
        UiRect drafts = hasDrafts ? rect(width - 270, 88) : null;
        boolean overflow = drafts != null && drafts.left() < fit.right() + 4;
        if (overflow) drafts = null;
        return new CartographyToolbarLayout(back, undo, redo, fit, saveDraft, publish, drafts, overflow);
    }

    private static UiRect rect(int x, int width) {
        return new UiRect(x, 6, x + width, 26);
    }
}
