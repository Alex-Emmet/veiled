package net.methanium.veiled.text;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import net.minecraft.locale.Language;
import org.junit.jupiter.api.Test;

final class LocalizationParityTest {
    @Test
    void germanContainsTheSameKeysAsEnglish() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        assertEquals(english.keySet(), german.keySet(), () -> "Locale key sets differ.\nMissing from German:\n"
            + String.join("\n", difference(english.keySet(), german.keySet())) + "\nMissing from English:\n"
            + String.join("\n", difference(german.keySet(), english.keySet())));
    }

    static Map<String, String> load(String locale) throws IOException {
        Map<String, String> result = new HashMap<>();
        try (var stream = LocalizationParityTest.class.getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
            assertNotNull(stream);
            Language.loadFromJson(stream, result::put);
        }
        return Map.copyOf(result);
    }

    private static Set<String> difference(Set<String> first, Set<String> second) {
        Set<String> result = new TreeSet<>(first);
        result.removeAll(second);
        return result;
    }
}
