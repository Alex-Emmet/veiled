package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

record LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs, Identifier sealTexture, Component title) {
    LetterModel { paragraphs = List.copyOf(paragraphs); }

    LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs) {
        this(id, kind, paragraphs, kind.seal().texture(),
            Component.translatable("letter.veiled.envelope." + kind.name().toLowerCase(Locale.ROOT)));
    }
}
