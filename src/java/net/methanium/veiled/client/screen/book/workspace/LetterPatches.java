package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;

final class LetterPatches {
    static final int SIZE = 16;
    static final LetterPatch[] CORNERS = { new LetterPatch(0, 0), new LetterPatch(0, 16), new LetterPatch(0, 32) };
    static final LetterPatch FILL = new LetterPatch(0, 48);
    static final LetterPatch[] BORDERS = {
        new LetterPatch(16, 0), new LetterPatch(32, 0), new LetterPatch(48, 0),
        new LetterPatch(16, 16), new LetterPatch(32, 16), new LetterPatch(48, 16),
        new LetterPatch(16, 32), new LetterPatch(32, 32), new LetterPatch(48, 32),
        new LetterPatch(16, 48), new LetterPatch(32, 48), new LetterPatch(48, 48)
    };
    private LetterPatches() {}
}
