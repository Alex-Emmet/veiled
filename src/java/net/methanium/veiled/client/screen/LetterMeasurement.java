package net.methanium.veiled.client.screen;

record LetterMeasurement(LetterModel model, LetterSizeMode mode, int width, int height, LetterTextLayout.Layout text) {
    boolean scrollable() {
        return mode == LetterSizeMode.OVERFLOW;
    }
}
