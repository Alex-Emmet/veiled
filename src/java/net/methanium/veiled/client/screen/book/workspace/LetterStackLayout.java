package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.gui.Font;

final class LetterStackLayout {
    static final int PREVIEW_LINES = 4;
    static final int TEXT_INSET = LetterPatches.SIZE + RoleBookLayout.SCREEN_MARGIN / 2;
    record Limits(int maxWidth, int maxHeight, int preview) {}
    record Placement(LetterMeasurement letter, UiRect bounds) {
        LetterModel model() { return letter.model(); }
    }
    private LetterStackLayout() {}

    static int previewHeight(Font font) { return previewHeight(font.lineHeight); }
    static int previewHeight(int lineHeight) {
        return TEXT_INSET + (PREVIEW_LINES - 1) * lineHeight + RoleBookLayout.SCREEN_MARGIN / 2;
    }

    static int previewHeight(LetterMeasurement letter, int lineHeight, int maximum) {
        // The next paper's transparent border exposes one extra line.
        int lines = Math.max(0, Math.min(PREVIEW_LINES, letter.text().lines()) - 1);
        return Math.min(maximum, Math.min(letter.height(),
            TEXT_INSET + lines * lineHeight + RoleBookLayout.SCREEN_MARGIN / 2));
    }

    static Limits limits(int count, UiRect area, int lineHeight) {
        int minimumPaperHeight = 2 * TEXT_INSET + lineHeight;
        int xStep = RoleBookLayout.SCREEN_MARGIN / 2;
        int offsets = Math.max(0, count - 1);
        int paperWidth = area.width() - xStep * offsets;
        if (area.height() < minimumPaperHeight + offsets || paperWidth <= 2 * TEXT_INSET) {
            throw new IllegalArgumentException("Letter area must fit borders and one text line");
        }
        int preview = previewHeight(lineHeight);
        if (count > 1) {
            preview = Math.min(preview, (area.height() - minimumPaperHeight) / (count - 1));
        }
        return new Limits(paperWidth, area.height() - preview * offsets, preview);
    }

    static List<Placement> place(List<LetterMeasurement> letters, UiRect area, int lineHeight) {
        if (letters.isEmpty()) return List.of();
        List<Placement> result = new ArrayList<>();
        int preview = limits(letters.size(), area, lineHeight).preview();
        // Share spare height evenly, stopping each preview when its whole paper is exposed.
        int extra = 0;
        int maximum = area.height();
        while (extra < maximum) {
            int candidate = (extra + maximum + 1) / 2;
            int bottom = area.top();
            boolean fits = true;
            for (var letter : letters) {
                if (bottom + letter.height() > area.bottom()) {
                    fits = false;
                    break;
                }
                bottom += Math.min(letter.height(), previewHeight(letter, lineHeight, preview) + candidate);
            }
            if (fits) extra = candidate;
            else maximum = candidate - 1;
        }
        int xStep = RoleBookLayout.SCREEN_MARGIN / 2;
        int y = area.top();
        for (int index = 0; index < letters.size(); index++) {
            var letter = letters.get(index);
            int x = area.left() + xStep * index;
            var paper = new UiRect(x, y, x + letter.width(), y + letter.height());
            result.add(new Placement(letter, paper));
            y += Math.min(letter.height(), previewHeight(letter, lineHeight, preview) + extra);
        }
        return List.copyOf(result);
    }
}
