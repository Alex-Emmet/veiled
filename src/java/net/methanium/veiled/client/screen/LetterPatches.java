package net.methanium.veiled.client.screen;

final class LetterPatches {
    static final int SIZE = 16;
    static final LetterPatch[] CORNERS = { new LetterPatch(0, 0), new LetterPatch(0, 16) };
    static final LetterPatch FILL = new LetterPatch(0, 32);
    static final LetterPatch[] BORDERS = {
        new LetterPatch(16, 0), new LetterPatch(32, 0), new LetterPatch(16, 16),
        new LetterPatch(32, 16), new LetterPatch(16, 32), new LetterPatch(32, 32)
    };
    private LetterPatches() {}
}
