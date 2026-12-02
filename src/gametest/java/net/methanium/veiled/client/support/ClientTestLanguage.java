package net.methanium.veiled.client.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Objects;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.util.FormattedCharSequence;

public final class ClientTestLanguage {
    private ClientTestLanguage() {}

    public static void withLanguage(Class<?> resourceOwner, String locale, Runnable body) {
        var previous = Language.getInstance();
        var translations = new HashMap<String, String>();
        try (var stream = resourceOwner.getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
            Language.loadFromJson(Objects.requireNonNull(stream), translations::put);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        try {
            Language.inject(new Language() {
                @Override public String getOrDefault(String key, String fallback) {
                    return translations.getOrDefault(key, previous.getOrDefault(key, fallback));
                }
                @Override public boolean has(String key) { return translations.containsKey(key) || previous.has(key); }
                @Override public boolean isDefaultRightToLeft() { return false; }
                @Override public FormattedCharSequence getVisualOrder(FormattedText text) {
                    return previous.getVisualOrder(text);
                }
            });
            body.run();
        } finally {
            Language.inject(previous);
        }
    }
}
