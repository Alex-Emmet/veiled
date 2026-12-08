package net.methanium.veiled.presentation.text;

import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import com.google.gson.stream.JsonReader;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.error.RuleErrorCode;
import net.methanium.veiled.network.ActionFailureProjector;
import net.minecraft.locale.Language;
import org.junit.jupiter.api.Test;

final class LocalizationParityTest {
    private static final Map<String, Map<String, String>> LOCALES = new HashMap<>();

    @Test
    void everyShopProductAndResultHasEnglishAndGermanTranslations() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        var productKeys = new HashSet<String>();
        for (var product : net.methanium.veiled.game.items.economy.EconomyConfig.defaults().products().values()) {
            productKeys.add("item." + product.definitionId().replace(':', '.'));
            productKeys.add("tooltip.veiled.shop." + product.definitionId().substring(product.definitionId().indexOf(':') + 1));
        }
        for (String key : productKeys) {
            assertTrue(english.containsKey(key), "Missing English shop translation: " + key);
            assertTrue(german.containsKey(key), "Missing German shop translation: " + key);
        }
        for (var result : net.methanium.veiled.network.payload.gameplay.shop.ShopResultCode.values()) {
            String key = "screen.veiled.shop.result." + result.name().toLowerCase(Locale.ROOT);
            assertTrue(english.containsKey(key), "Missing English shop result: " + key);
            assertTrue(german.containsKey(key), "Missing German shop result: " + key);
        }
    }

    @Test void cartographyControlsAndValidationHaveBothTranslations() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);
            for (String key : java.util.List.of("key.veiled.open_map", "screen.veiled.map.title", "screen.veiled.map_editor.tab.cartography",
                    "screen.veiled.cartography.create", "screen.veiled.cartography.projection", "screen.veiled.cartography.capture_corner"))
                assertTrue(translations.containsKey(key), locale + " missing " + key);
            for (String code : java.util.List.of("pages", "settings", "id", "name", "dimensions", "projection", "drawing", "elements", "element",
                    "clipped", "hotspots", "polygon", "link", "focus", "reverse", "action", "regions", "region", "overlap", "base", "unreachable", "no_regions", "page_no_regions", "size", "incoming", "stale"))
                assertTrue(translations.containsKey("validation.veiled.cartography." + code), locale + " missing cartography " + code);
        }
    }
    @Test
    void everyGameSettingHasSemanticTooltip() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        for (var definition : net.methanium.veiled.config.settings.GameSettingCatalog.all()) {
            String snake = definition.id().replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
            String label = "setting.veiled." + snake;
            String tooltip = label + ".tooltip";
            assertTrue(english.containsKey(label), () -> "Missing English label: " + label);
            assertTrue(german.containsKey(label), () -> "Missing German label: " + label);
            assertTrue(english.containsKey(tooltip), () -> "Missing English tooltip: " + tooltip);
            assertTrue(german.containsKey(tooltip), () -> "Missing German tooltip: " + tooltip);
        }
    }

    @Test
    void germanContainsTheSameKeysAsEnglish() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        assertEquals(english.keySet(), german.keySet(), () -> "Locale key sets differ.\nMissing from German:\n"
            + String.join("\n", difference(english.keySet(), german.keySet())) + "\nMissing from English:\n"
            + String.join("\n", difference(german.keySet(), english.keySet())));
    }

    @Test
    void editorSaveStagesAndOutcomesHaveBothTranslations() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);
            for (var phase : net.methanium.veiled.map.authoring.progress.EditorSaveProgress.Phase.values()) {
                String key = "screen.veiled.map_editor.phase." + phase.name().toLowerCase(Locale.ROOT);
                assertTrue(translations.containsKey(key), () -> locale + " missing " + key);
            }
            for (String suffix : java.util.List.of("draft", "publish", "automatic", "draft_saved", "publish_saved",
                    "automatic_saved", "failed", "committed_with_problem", "reconciliation_required", "revision")) {
                String key = "screen.veiled.map_editor.progress." + suffix;
                assertTrue(translations.containsKey(key), () -> locale + " missing " + key);
            }
        }
    }

    @Test
    void componentArgumentSlotsMatchAcrossLocales() throws IOException {
        var english = load("en_us");
        var german = load("de_de");
        assertEquals(english.keySet(), german.keySet());
        for (String key : english.keySet()) {
            assertEquals(TranslationSourceAudit.argumentSlots(english.get(key)),
                TranslationSourceAudit.argumentSlots(german.get(key)), key);
        }
    }

    @Test
    void literalComponentUsesMatchTheCatalogue() throws IOException {
        var root = java.nio.file.Path.of(System.getProperty("veiled.sourceRoot"));
        var audit = TranslationSourceAudit.production(root);
        var failures = TranslationSourceAudit.violations(audit, load("en_us"));
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
        assertTrue(audit.dynamic().stream().anyMatch(use -> use.contains("GameTerm.GRIMOIRE")));
    }

    @Test
    void roomReadinessFeedbackAndGrimoireUseCanonicalKeys() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var catalogue = load(locale);
            assertTrue(catalogue.containsKey(GameTerm.GRIMOIRE.nameTranslationKey()), locale);
            for (var status : net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.values()) {
                if (status == net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED) continue;
                String key = "screen.veiled.room.ready_result." + status.name().toLowerCase(Locale.ROOT);
                assertTrue(catalogue.containsKey(key), () -> locale + " missing " + key);
            }
        }
    }

    @Test
    void actionWindowRejectionsHaveTranslations() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);
            assertTrue(translations.containsKey("error.veiled.nominator_cannot_nominate"),
                locale + " is missing nominator rejection text");

            for (String key : java.util.List.of(
                    "error.veiled.not_free_day",
                    "error.veiled.not_open_day",
                    "error.veiled.not_night")) {
                assertTrue(translations.containsKey(key), () -> locale + " is missing " + key);
            }
        }
    }

    @Test
    void everyRuleCodeProjectsToBothLocales() throws IOException {
        for (String locale : List.of("en_us", "de_de")) {
            var translations = load(locale);
            for (RuleErrorCode code : RuleErrorCode.values()) {
                var projected = ActionFailureProjector.project(GameRuleException.of(code));
                assertTrue(translations.containsKey(projected.messageKey()),
                    () -> locale + " is missing " + projected.messageKey());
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
        for (var entry : net.methanium.veiled.game.knowledge.information.value.InformationPresentations.all().entrySet()) {
            String key = entry.getValue().sourceLabelTranslationKey();
            assertTrue(english.containsKey(key), entry.getKey() + " missing EN " + key);
            assertTrue(german.containsKey(key), entry.getKey() + " missing DE " + key);
        }
    }

    @Test
    void registeredAbilitiesHaveTranslationsAndRemovedAbilitiesDoNot() throws IOException {
        net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.initialize();
        var english = load("en_us");
        var german = load("de_de");
        for (var ability : net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry.all()) {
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
            "letter.veiled.role.hitman_completed");

        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);

            for (String key : required) {
                assertTrue(translations.containsKey(key), () -> locale + " is missing " + key);
            }
        }
    }

    @Test
    void publicRoleRulesHaveTranslations() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            var translations = load(locale);
            for (int plagueInterval : java.util.List.of(0, 2)) {
                var rules = net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(net.methanium.veiled.game.fixtures.PublicRoleRulesFixture.values(java.util.Map.of("hunterTrophyThreshold", 2, "devourerWinThreshold", 2, "plagueInfectionInterval", plagueInterval)));
                for (var rule : rules) {
                    for (String suffix : java.util.List.of("possible", "guaranteed")) {
                        String key = "letter.veiled.roster.rule." + rule.ruleId() + "." + suffix;
                        assertTrue(translations.containsKey(key), () -> locale + " missing public rule " + key);
                    }
                    for (var argument : rule.arguments()) {
                        if (argument instanceof net.methanium.veiled.game.content.description.PublicRuleArgument.TranslationValue value) {
                            assertTrue(translations.containsKey(value.translationKey()),
                                () -> locale + " missing argument translation " + value.translationKey());
                        }
                    }
                }
            }
        }
    }

    @Test
    void everyPublicRoleSettingIsProjected() {
        var settings = net.methanium.veiled.config.role.CoreRoleRuleSettings.all().stream()
            .filter(setting -> setting.disclosure()
                == net.methanium.veiled.config.role.RoleRuleDisclosure.PUBLIC_ROSTER_RULE)
            .map(net.methanium.veiled.config.role.RoleRuleSetting::id)
            .collect(java.util.stream.Collectors.toSet());
        for (int interval : java.util.List.of(0, 2)) {
            var rules = net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(net.methanium.veiled.game.fixtures.PublicRoleRulesFixture.values(java.util.Map.of("hunterTrophyThreshold", 2, "devourerWinThreshold", 2, "plagueInfectionInterval", interval)));
            assertTrue(rules.stream().allMatch(rule ->
                !net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.settingIds(rule.ruleId()).isEmpty()));
            assertEquals(settings,
                net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.projectedSettingIds(rules));
        }
    }


    @Test
    void localeFilesContainNoDuplicateKeys() throws IOException {
        for (String locale : java.util.List.of("en_us", "de_de")) {
            String path = "/assets/veiled/lang/" + locale + ".json";
            try (var stream = LocalizationParityTest.class.getResourceAsStream(path)) {
                assertNotNull(stream, "Missing " + path);
                try (JsonReader reader = new JsonReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    Set<String> seen = new HashSet<>();
                    reader.beginObject();
                    while (reader.hasNext()) {
                        String key = reader.nextName();
                        assertTrue(seen.add(key), () -> locale + " contains duplicate localization key: " + key);
                        reader.skipValue();
                    }
                    reader.endObject();
                }
            }
        }
    }

    static synchronized Map<String, String> load(String locale) throws IOException {
        var cached = LOCALES.get(locale);
        if (cached != null) return cached;

        Map<String, String> result = new HashMap<>();
        try (var stream = LocalizationParityTest.class.getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
            assertNotNull(stream);
            Language.loadFromJson(stream, result::put);
        }
        var translations = Map.copyOf(result);
        LOCALES.put(locale, translations);
        return translations;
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
