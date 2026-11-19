package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.minecraft.client.gui.Font;

final class LetterSizing {
    private LetterSizing() {}

    static LetterMeasurement measure(LetterModel model, Font font, int maxWidth, int maxHeight) {
        int padding = LetterStackLayout.TEXT_INSET * 2;
        int naturalWidth = LetterTextLayout.unwrappedWidth(model.paragraphs(), font) + padding;
        var natural = LetterTextLayout.layoutUnwrapped(model.paragraphs(), font);
        int naturalHeight = natural.lines() * font.lineHeight + padding;
        if (naturalWidth <= maxWidth && naturalHeight <= maxHeight) {
            return new LetterMeasurement(model, LetterSizeMode.COMPACT, naturalWidth, naturalHeight, natural);
        }

        var wrapped = LetterTextLayout.layout(model.paragraphs(), font, maxWidth - padding);
        int fittedHeight = wrapped.lines() * font.lineHeight + padding;
        if (fittedHeight <= maxHeight) {
            return new LetterMeasurement(model, LetterSizeMode.FITTED, maxWidth, fittedHeight, wrapped);
        }
        return new LetterMeasurement(model, LetterSizeMode.OVERFLOW, maxWidth, maxHeight, wrapped);
    }
}
