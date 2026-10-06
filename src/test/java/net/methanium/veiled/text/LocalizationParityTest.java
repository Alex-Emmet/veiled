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

    @Test
    void actionWindowRejectionsHaveTranslations() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);

            for (String key : java.util.List.of(
                    "error.veiled.not_free_day",
                    "error.veiled.not_open_day",
                    "error.veiled.not_night")) {
                assertTrue(translations.containsKey(key), () -> locale + " is missing " + key);
            }
        }
    }

    @Test
    void slayerUsesOpenDayTimingTranslation() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);

            assertTrue(translations.containsKey("timing.veiled.once_per_game_open_day"));
            assertFalse(translations.containsKey("timing.veiled.once_per_game_day"));
        }
    }

    @Test
    void informationSourceLabelsExistInBothLocales() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        for (var entry : net.methanium.veiled.game.information.InformationPresentations.all().entrySet()) {
            String key = entry.getValue().sourceLabelTranslationKey();
            assertTrue(english.containsKey(key), entry.getKey() + " missing EN " + key);
            assertTrue(german.containsKey(key), entry.getKey() + " missing DE " + key);
        }
    }

    @Test
    void registeredAbilitiesHaveTranslationsAndRemovedAbilitiesDoNot() throws IOException {
        net.methanium.veiled.game.ability.AbilityRegistry.initialize();
        var english = load("en_us");
        var german = load("de_de");
        for (var ability : net.methanium.veiled.game.ability.AbilityRegistry.all()) {
            if (ability.id().startsWith("test_")) continue;
            for (String key : java.util.List.of(ability.nameTranslationKey(), ability.descriptionTranslationKey())) {
                assertTrue(english.containsKey(key), ability.id() + " missing EN " + key);
                assertTrue(german.containsKey(key), ability.id() + " missing DE " + key);
            }
        }
        for (String removed : java.util.List.of("devourer_release", "plaguebearer_cleanup", "provocateur_info", "provocateur_report")) {
            for (var locale : java.util.List.of(english, german)) {
                assertFalse(locale.containsKey("ability.veiled." + removed + ".name"));
                assertFalse(locale.containsKey("ability.veiled." + removed + ".description"));
            }
        }
    }

    @Test
    void requiredRuntimeLetterKeysExist() throws IOException {
        var required = java.util.Set.of(
            "letter.veiled.role.hitman_contract",
            "letter.veiled.role.hitman_completed",
            "letter.veiled.roster.rule.plague_interval_once.possible",
            "letter.veiled.roster.rule.plague_interval_once.guaranteed",
            "letter.veiled.roster.rule.plague_interval_repeat.possible",
            "letter.veiled.roster.rule.plague_interval_repeat.guaranteed",
            "letter.veiled.roster.rule.hitman_progress.possible",
            "letter.veiled.roster.rule.hitman_progress.guaranteed");

        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);

            for (String key : required) {
                assertTrue(translations.containsKey(key), () -> locale + " is missing " + key);
            }
        }
    }

    static Map<String, String> load(String locale) throws IOException {
        Map<String, String> result = new HashMap<>();
        try (var stream = LocalizationParityTest.class.getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
            assertNotNull(stream);
            Language.loadFromJson(stream, result::put);
        }
        return Map.copyOf(result);
    }

    @Test
    void translationsDescribeRulesRatherThanResolutionInternals() throws IOException {
        String english = String.join("\n", load("en_us").values());
        String german = String.join("\n", load("de_de").values());
        assertFalse(english.contains("lethal batch"));
        assertFalse(english.contains("lethal contribution"));
        assertFalse(german.contains("tödlichen Auflösung"));
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);
            for (String removed : java.util.List.of("gui.veiled.ready", "gui.veiled.night_ready",
                    "gui.veiled.ready_when_finished", "phase.veiled.night_selection", "phase.veiled.night_resolution",
                    "term.veiled.required_yes.name", "term.veiled.required_yes.description")) {
                assertFalse(translations.containsKey(removed), removed);
            }
            assertFalse(translations.values().stream().anyMatch(value -> value.contains("[[term:required_yes|")));
            assertFalse(translations.entrySet().stream().filter(entry -> entry.getKey().contains("flowergirl"))
                .anyMatch(entry -> entry.getValue().contains("[[term:base_vote|")));
            assertFalse(translations.keySet().stream().anyMatch(key -> key.startsWith("term.veiled.ghost_vote")));
        }
    }

    private static Set<String> difference(Set<String> first, Set<String> second) {
        Set<String> result = new TreeSet<>(first);
        result.removeAll(second);
        return result;
    }
}
