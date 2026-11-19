package net.methanium.veiled.presentation.journal.render;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.presentation.text.VeiledMarkup;

public final class EnglishCatalog {
    private static final Map<String, String> STRINGS = load();

    private EnglishCatalog() {}

    public static String text(String key) {
        return STRINGS.getOrDefault(key, key);
    }

    public static String roleName(String roleId) {
        return requireText(RoleRegistry.get(roleId).nameTranslationKey());
    }

    public static String roleDescription(String roleId) {
        return plainText(RoleRegistry.get(roleId).abilityTranslationKey());
    }

    public static String requireText(String key) {
        String value = STRINGS.get(key);
        if (value == null) throw new IllegalArgumentException("Missing English translation: " + key);
        return value;
    }

    public static boolean hasText(String key) { return STRINGS.containsKey(key); }

    public static String plainText(String key) {
        return VeiledMarkup.parse(requireText(key)).plainText();
    }

    public static String abilityName(String abilityId) {
        String key = "ability.veiled." + abilityId + ".name";
        if (hasText(key)) return text(key);
        return text(AbilityRegistry.get(abilityId).nameTranslationKey());
    }

    private static Map<String, String> load() {
        String path = "/assets/veiled/lang/en_us.json";
        InputStream stream = EnglishCatalog.class.getResourceAsStream(path);
        if (stream == null) {
            throw new IllegalStateException("Missing English translations: " + path);
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            JsonObject json = JsonParser.parseReader(reader).getAsJsonObject();
            Map<String, String> strings = new HashMap<>();
            for (var entry : json.entrySet()) {
                strings.put(entry.getKey(), entry.getValue().getAsString());
            }
            return Map.copyOf(strings);
        } catch (Exception exception) {
            throw new IllegalStateException("Could not load English translations", exception);
        }
    }
}
