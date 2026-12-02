package net.methanium.veiled.presentation.text;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

final class GlossaryMarkupAuditTest {
    private static final Pattern MARKUP = Pattern.compile("\\[\\[[^]]+]]");
    private static final Pattern SEMANTIC_MARKUP = Pattern.compile("\\[\\[(term|role):([a-z0-9_]+)\\|");
    private static final Map<String, Pattern> GLOSSARY_WORDS = Map.ofEntries(
        Map.entry("villager", Pattern.compile("\\bVillagers?\\b")),
        Map.entry("burdener", Pattern.compile("\\bBurdeners?\\b")),
        Map.entry("accomplice", Pattern.compile("\\bAccomplices?\\b")),
        Map.entry("instigator", Pattern.compile("\\bInstigators?\\b")),
        Map.entry("registration", Pattern.compile("\\bRegistration\\b")),
        Map.entry("execution", Pattern.compile("\\bExecutions?\\b")),
        Map.entry("nomination", Pattern.compile("\\bNominations?\\b")),
        Map.entry("protection", Pattern.compile("\\bProtection\\b")),
        Map.entry("succession", Pattern.compile("\\bSuccession\\b|\\bsuccessor\\b")));

    @Test
    void abilitiesMarkCanonicalGlossaryWords() throws IOException {
        var problems = new ArrayList<String>();
        LocalizationParityTest.load("en_us").forEach((key, value) -> {
            if (!key.startsWith("role.veiled.")) return;
            if (!key.endsWith(".ability") && !key.endsWith(".after_death")) return;
            String outsideMarkup = MARKUP.matcher(value).replaceAll("");
            GLOSSARY_WORDS.forEach((term, pattern) -> {
                if (pattern.matcher(outsideMarkup).find()) problems.add(key + " contains unmarked " + term);
            });
        });
        assertTrue(problems.isEmpty(), () -> String.join("\n", problems));
    }

    @Test
    void newRoleDescriptionsExposeRequiredTermsInEveryLocale() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var text = LocalizationParityTest.load(locale);

            assertContainsTerms(text.get("role.veiled.hitman.ability"),
                "living", "instigator_night_kill", "villager", "burdener", "true_identity", "evil");

            assertContainsTerms(text.get("role.veiled.hunter.ability"),
                "registration", "living", "evil");

            assertContainsTerms(text.get("role.veiled.devourer.ability"),
                "living", "passing_threshold", "instigator_night_kill", "unreliable_information", "evil");

            assertContainsTerms(text.get("role.veiled.scythe.ability"), "living");

            assertContainsTerms(text.get("role.veiled.plaguebearer.ability"),
                "living", "alive_neighbour", "burdener", "accomplice", "evil");

            assertContainsTerms(text.get("role.veiled.martyr.ability"), "execution", "evil");
            assertContainsTerms(text.get("role.veiled.demagogue.ability"), "nomination", "execution", "evil");
            assertContainsTerms(text.get("role.veiled.provocateur.ability"), "nomination", "registration");
            assertContainsTerms(text.get("role.veiled.prosecutor.ability"),
                "living", "evil", "nomination", "execution");

            assertContainsTerms(text.get("role.veiled.heretic.ability"),
                "possible_role", "registration", "execution", "evil");

            assertContainsTerms(text.get("role.veiled.turncoat.ability"), "evil", "execution", "living", "good");

        }
    }

    @Test
    void roleDescriptionSemanticMarkupMatchesAcrossLocalesAndUsesKnownRoles() throws IOException {
        net.methanium.veiled.game.content.role.definition.RoleRegistry.initialize();
        var english = LocalizationParityTest.load("en_us");
        var german = LocalizationParityTest.load("de_de");
        var problems = new ArrayList<String>();
        english.keySet().stream().filter(key -> key.startsWith("role.veiled.")
            && (key.endsWith(".ability") || key.endsWith(".after_death"))
            || key.startsWith("ability.veiled.") && key.endsWith(".description")).forEach(key -> {
                var englishMarkup = semanticMarkup(english.get(key));
                var germanMarkup = semanticMarkup(german.get(key));
                if (!englishMarkup.equals(germanMarkup)) problems.add(key + " semantic markup differs: EN "
                    + englishMarkup + ", DE " + germanMarkup);
                VeiledMarkup.parse(english.get(key));
                VeiledMarkup.parse(german.get(key));
                var matcher = SEMANTIC_MARKUP.matcher(english.get(key));
                while (matcher.find()) {
                    if (matcher.group(1).equals("role")
                            && net.methanium.veiled.game.content.role.definition.RoleRegistry.find(matcher.group(2)).isEmpty()) {
                        problems.add(key + " links unknown role " + matcher.group(2));
                    }
                }
            });
        assertTrue(problems.isEmpty(), () -> String.join("\n", problems));
    }

    private static java.util.List<String> semanticMarkup(String text) {
        var result = new java.util.TreeSet<String>();
        var matcher = SEMANTIC_MARKUP.matcher(text);
        while (matcher.find()) result.add(matcher.group(1) + ":" + matcher.group(2));
        return java.util.List.copyOf(result);
    }

    private static void assertContainsTerms(String value, String... terms) {
        for (String term : terms) {
            assertTrue(value != null && value.contains("[[term:" + term + "|"),
                () -> "Missing [[" + term + "]] markup in: " + value);
        }
    }
}
