package net.methanium.veiled.journal;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.role.RoleRegistry;

public final class EnglishCatalog {
    private static final Map<String, String> STRINGS = load();

    private EnglishCatalog() {}

    public static String text(String key) {
        return STRINGS.getOrDefault(key, key);
    }

    public static String roleName(String roleId) {
        return text(RoleRegistry.get(roleId).nameTranslationKey());
    }

    public static String roleDescription(String roleId) {
        return text(RoleRegistry.get(roleId).descriptionTranslationKey());
    }

    public static String abilityName(String abilityId) {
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
