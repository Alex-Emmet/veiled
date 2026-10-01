package net.methanium.veiled.client.screen;

import java.util.List;

record LetterParagraph(List<LetterSpan> spans, int lineSpacing) {
    LetterParagraph(List<LetterSpan> spans) { this(spans, 2); }
    LetterParagraph { spans = List.copyOf(spans); }
}
