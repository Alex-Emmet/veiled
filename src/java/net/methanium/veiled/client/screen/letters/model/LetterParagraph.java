package net.methanium.veiled.client.screen.letters.model;

import java.util.List;

public record LetterParagraph(List<LetterSpan> spans, int lineSpacing) {
    public LetterParagraph(List<LetterSpan> spans) { this(spans, 2); }
    public LetterParagraph { spans = List.copyOf(spans); }
}
