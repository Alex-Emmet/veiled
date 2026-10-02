package net.methanium.veiled.text;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

final class GlossaryMarkupAuditTest {
    private static final Pattern MARKUP = Pattern.compile("\\[\\[[^]]+]]");
    private static final Map<String, Pattern> GLOSSARY_WORDS = Map.ofEntries(
        Map.entry("villager", Pattern.compile("\\bVillagers?\\b")),
        Map.entry("burdener", Pattern.compile("\\bBurdeners?\\b")),
        Map.entry("accomplice", Pattern.compile("\\bAccomplices?\\b")),
        Map.entry("instigator", Pattern.compile("\\bInstigators?\\b")),
        Map.entry("registration", Pattern.compile("\\bRegistration\\b")),
        Map.entry("execution", Pattern.compile("\\bExecutions?\\b")),
        Map.entry("nomination", Pattern.compile("\\bNominations?\\b")));

    @Test
    void abilitiesMarkCanonicalGlossaryWords() throws IOException {
        var problems = new ArrayList<String>();
        LocalizationParityTest.load("en_us").forEach((key, value) -> {
            if (!key.startsWith("role.veiled.") || !key.endsWith(".ability")) return;
            String outsideMarkup = MARKUP.matcher(value).replaceAll("");
            GLOSSARY_WORDS.forEach((term, pattern) -> {
                if (pattern.matcher(outsideMarkup).find()) problems.add(key + " contains unmarked " + term);
            });
        });
        assertTrue(problems.isEmpty(), () -> String.join("\n", problems));
    }
}
