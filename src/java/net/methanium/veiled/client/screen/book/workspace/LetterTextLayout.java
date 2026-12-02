package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterParagraph;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import net.minecraft.client.gui.Font;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

final class LetterTextLayout {
    private static final Pattern WORDS = Pattern.compile("\\s+|\\S+");
    record PositionedSpan(FormattedCharSequence text, int x, int line, int width, LetterAction action) {}
    record Layout(List<PositionedSpan> spans, int lines) {}
    private LetterTextLayout() {}

    private static LetterAction action(LetterSpan span) {
        if (span.action() != null) return span.action();
        String target = span.text().getStyle().getInsertion();
        return target != null && target.startsWith("term:") ? new LetterAction.OpenTerm(target.substring(5)) : null;
    }

    static int unwrappedWidth(List<LetterParagraph> paragraphs, Font font) {
        int widest = 0;
        for (var paragraph : paragraphs) {
            int width = 0;
            for (var span : paragraph.spans()) width += font.width(span.text());
            widest = Math.max(widest, width);
        }
        return widest;
    }

    static Layout layoutUnwrapped(List<LetterParagraph> paragraphs, Font font) {
        List<PositionedSpan> positioned = new ArrayList<>();
        int line = 0;
        for (var paragraph : paragraphs) {
            int x = 0;
            for (var span : paragraph.spans()) {
                var text = span.text().copy().withStyle(style ->
                    (style.getColor() == null ? style.withColor(ChatFormatting.DARK_GRAY) : style).withoutShadow());
                int width = font.width(text);
                var normal = text.getVisualOrderText();
                positioned.add(new PositionedSpan(normal, x, line, width, action(span)));
                x += width;
            }
            line += paragraph.lineSpacing();
        }
        return new Layout(List.copyOf(positioned), paragraphs.isEmpty() ? 0 : line - paragraphs.getLast().lineSpacing() + 1);
    }

    static Layout layout(List<LetterParagraph> paragraphs, Font font, int width) {
        width = Math.max(1, width);
        List<PositionedSpan> positioned = new ArrayList<>();
        int x = 0;
        int line = 0;
        for (var paragraph : paragraphs) {
            for (var span : paragraph.spans()) {
                Component styled = span.text().copy().withStyle(style ->
                    (style.getColor() == null ? style.withColor(ChatFormatting.DARK_GRAY) : style).withoutShadow());
                // Semantic spans stay together unless wider than the entire paper.
                List<Component> pieces = new ArrayList<>();
                if (span.action() != null || span.text().getStyle().getHoverEvent() != null) pieces.add(styled);
                else {
                    var words = WORDS.matcher(span.text().getString());
                    while (words.find()) pieces.add(Component.literal(words.group()).setStyle(styled.getStyle()));
                }
                for (Component piece : pieces) {
                    boolean whitespace = piece.getString().isBlank();
                    int pieceWidth = font.width(piece);
                    if (x > 0 && x + pieceWidth > width) { x = 0; line++; }
                    if (whitespace && x == 0) continue;
                    if (whitespace) {
                        x += pieceWidth;
                        continue;
                    }
                    var wrapped = font.split(piece, width);
                    for (int index = 0; index < wrapped.size(); index++) {
                        if (index > 0) { x = 0; line++; }
                        var text = wrapped.get(index);
                        int textWidth = font.width(text);
                        positioned.add(new PositionedSpan(text, x, line, textWidth, action(span)));
                        x += textWidth;
                    }
                }
            }
            x = 0;
            line += paragraph.lineSpacing();
        }
        return new Layout(List.copyOf(positioned), paragraphs.isEmpty() ? 0 : line - paragraphs.getLast().lineSpacing() + 1);
    }
}
