package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

record LetterMeasurement(LetterModel model, LetterSizeMode mode, int width, int height, LetterTextLayout.Layout text) {
    boolean scrollable() {
        return mode == LetterSizeMode.OVERFLOW;
    }
}
