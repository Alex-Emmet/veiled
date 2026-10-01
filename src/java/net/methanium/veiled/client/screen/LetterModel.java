package net.methanium.veiled.client.screen;

import java.util.List;

record LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs) {
    LetterModel { paragraphs = List.copyOf(paragraphs); }
}
