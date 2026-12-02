package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.client.gui.GuiGraphicsExtractor;

final class LetterRenderer {
    private final LetterPaperRenderer paperRenderer = new LetterPaperRenderer();
    private final Map<String, Long> seeds = new HashMap<>();

    void extract(GuiGraphicsExtractor graphics, LetterModel model, UiRect paper, boolean hoveredClose) {
        long seed = seeds.computeIfAbsent(model.id(), ignored -> ThreadLocalRandom.current().nextLong());
        paperRenderer.extract(graphics, paper, seed, true, hoveredClose);
    }
}
