package net.methanium.veiled.client.screen;

import java.io.IOException;
import java.util.HashMap;

import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

public final class LetterTranslations implements AutoCloseable {
    private final Language previous = Language.getInstance();

    public LetterTranslations(String locale) throws IOException {
        var translations = new HashMap<String, String>();
        try (var stream = getClass().getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
            if (stream == null) throw new IOException("Missing letter translations");
            Language.loadFromJson(stream, translations::put);
        }
        Language.inject(new Language() {
            @Override
            public String getOrDefault(String key, String fallback) { return translations.getOrDefault(key, fallback); }
            @Override
            public boolean has(String key) { return translations.containsKey(key); }
            @Override
            public boolean isDefaultRightToLeft() { return false; }
            @Override
            public FormattedCharSequence getVisualOrder(FormattedText text) { return previous.getVisualOrder(text); }
        });
    }

    @Override
    public void close() { Language.inject(previous); }
}
