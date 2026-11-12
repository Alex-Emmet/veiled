package net.methanium.veiled.client.screen;

import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

record LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs, Identifier sealTexture, Component title,
        net.methanium.veiled.recap.model.RecapKey recapKey) {
    LetterModel {
        paragraphs = List.copyOf(paragraphs);
        if ((kind == LetterKind.LAST_MATCH) != (recapKey != null) || recapKey != null && !paragraphs.isEmpty())
            throw new IllegalArgumentException("Invalid envelope target");
    }

    LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs, Identifier sealTexture, Component title) {
        this(id, kind, paragraphs, sealTexture, title, null);
    }

    LetterModel(String id, LetterKind kind, List<LetterParagraph> paragraphs) {
        this(id, kind, paragraphs, kind.seal().texture(),
            Component.translatable("letter.veiled.envelope." + kind.name().toLowerCase(Locale.ROOT)));
    }
}
