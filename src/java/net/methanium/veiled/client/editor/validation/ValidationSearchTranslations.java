package net.methanium.veiled.client.editor.validation;

import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.TreeSet;
import net.methanium.veiled.Veiled;
import net.minecraft.client.Minecraft;
import net.minecraft.locale.Language;

final class ValidationSearchTranslations {
    private static long resourceGeneration = -1;
    private static String selectedLanguage;
    private static java.util.Set<String> cachedKeys = java.util.Set.of();
    private ValidationSearchTranslations() {}

    static java.util.List<String> matchingCodes(String query) {
        String needle = query.strip().toLowerCase(Locale.ROOT);
        if (needle.isEmpty()) return java.util.List.of();
        var client = Minecraft.getInstance();
        long generation = net.methanium.veiled.client.recap.ClientMatchRecapStore.resourceGeneration();
        String language = client.getLanguageManager().getSelected();
        if (generation != resourceGeneration || !language.equals(selectedLanguage)) {
            cachedKeys = keys(client, language);
            resourceGeneration = generation;
            selectedLanguage = language;
        }
        var matches = new ArrayList<String>();
        for (var key : cachedKeys) {
            if (Language.getInstance().getOrDefault(key).toLowerCase(Locale.ROOT).contains(needle)) {
                matches.add(key.substring("validation.veiled.".length()));
                if (matches.size() == 1024) break;
            }
        }
        return java.util.List.copyOf(matches);
    }

    private static java.util.Set<String> keys(Minecraft client, String selected) {
        var keys = new TreeSet<String>();
        for (String language : new java.util.LinkedHashSet<>(java.util.List.of("en_us", selected))) {
            try {
                for (var resource : client.getResourceManager().getResourceStack(Veiled.id("lang/" + language + ".json"))) {
                    try (var input = resource.open()) {
                        byte[] bytes = input.readNBytes(1048577);
                        if (bytes.length > 1048576) continue;
                        var object = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
                        object.keySet().stream().filter(key -> key.startsWith("validation.veiled.")).forEach(keys::add);
                    }
                }
            } catch (RuntimeException | java.io.IOException ignored) { }
        }
        return java.util.Collections.unmodifiableSortedSet(keys);
    }
}
