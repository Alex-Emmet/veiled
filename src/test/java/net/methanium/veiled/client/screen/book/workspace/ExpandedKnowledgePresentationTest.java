package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;

class ExpandedKnowledgePresentationTest {
    @Test
    void expandedRoleAndSupportKeysExistInBothLocales() throws Exception {
        var prefixes = new java.util.ArrayList<>(List.of("knowledge.veiled.safe_claim.", "knowledge.veiled.role_article",
            "tooltip.veiled.target.exorcist_previous", "feedback.veiled.action.interfered", "feedback.veiled.revived",
            "feedback.veiled.role_changed", "timing.veiled.once_per_game_night_except_first", "timing.veiled.game_start",
            "timing.veiled.instigator_executed", "term.veiled.succession.", "term.veiled.active_night_ability.",
            "term.veiled.pass.", "term.veiled.safe_claim.", "term.veiled.lineage.", "term.veiled.role_state."));
        for (String role : List.of("steward", "knight", "noble", "shugenja", "seamstress", "chambermaid", "nightwatchman",
                "exorcist", "professor", "farmer", "snitch", "zealot", "klutz", "mastermind", "fang_gu")) {
            prefixes.add("role.veiled." + role + ".");
            prefixes.add("ability.veiled." + role + "_");
            prefixes.add("knowledge.veiled." + role);
            prefixes.add("letter.veiled.info." + role);
            prefixes.add("letter.veiled.info.history." + role);
            prefixes.add("win.veiled." + role + ".");
            prefixes.add("public.veiled." + role + ".");
        }
        prefixes.add("letter.veiled.info.safe_claim");
        java.util.Set<String> keys;
        try (var stream = getClass().getResourceAsStream("/assets/veiled/lang/en_us.json");
                var reader = new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8)) {
            keys = com.google.gson.JsonParser.parseReader(reader).getAsJsonObject().keySet().stream()
                .filter(key -> prefixes.stream().anyMatch(key::startsWith)).collect(java.util.stream.Collectors.toSet());
        }
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                for (String key : keys) assertTrue(net.minecraft.locale.Language.getInstance().has(key), locale + " missing " + key);
            }
        }
    }

    @Test
    void chambermaidAndSeamstressRenderChosenPairAndGrammaticalResults() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = LetterTestViews.game(reference, List.of());
                var subject = InformationSubject.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB));
                for (int count = 0; count < 3; count++) {
                    var entry = new KnowledgeView(ObservationType.COUNT_RESULT, subject, InformationValue.integer(count),
                        "chambermaid_info", 1, MatchPhase.NIGHT_RESOLUTION);
                    String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                    assertTrue(text.contains("Alice"));
                    assertTrue(text.contains("Bob"));
                    assertTrue(text.startsWith((locale.equals("en_us") ? List.of("Neither", "Exactly one", "Both")
                        : List.of("Weder", "Genau einer", "Sowohl")).get(count)));
                    assertEquals(text, KnowledgeTextFormatter.format(game, entry).getString());
                }
                for (boolean same : List.of(true, false)) {
                    var entry = new KnowledgeView(ObservationType.BOOLEAN_RESULT, subject, InformationValue.yesNo(same),
                        "seamstress_info", 1, MatchPhase.NIGHT_RESOLUTION);
                    String text = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                    assertTrue(text.contains(locale.equals("en_us") ? "Alice and Bob" : "Alice und Bob"));
                    assertTrue(text.contains(locale.equals("en_us") ? same ? "same team" : "different teams"
                        : same ? "dasselbe Team" : "unterschiedliche Teams"));
                    assertEquals(text, KnowledgeTextFormatter.format(game, entry).getString());
                }
            }
        }
    }

    @Test
    void safeClaimFactsRenderSingularPluralAndOxfordCommaWithoutLosingRoleLinks() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = LetterTestViews.game(reference, List.of());
                for (String source : List.of("instigator_safe_claims", "snitch_safe_claims")) {
                    for (var roles : List.of(List.of("monk"), List.of("monk", "chef"), List.of("monk", "chef", "steward"))) {
                        boolean snitch = source.equals("snitch_safe_claims");
                        if (snitch && roles.size() != 3) continue;
                        var subject = snitch ? InformationSubject.player(LetterTestViews.ALICE) : InformationSubject.none();
                        var entry = new KnowledgeView(ObservationType.ROLE_ABSENT, subject, InformationValue.roles(roles),
                            source, 0, MatchPhase.STARTING);
                         String expected = snitch ? "The Snitch Alice told you that Monk, Chef and Steward do not appear in this game." : switch (roles.size()) {
                            case 1 -> "You learn that the Monk was not selected for this game.";
                            case 2 -> "You learn that the Monk and the Chef were not selected for this game.";
                            default -> "You learn that the Monk, the Chef, and the Steward were not selected for this game.";
                        };
                        if (locale.equals("de_de")) expected = snitch
                            ? "Der Spitzel Alice hat dir mitgeteilt, dass Mönch, Koch und Verwalter Rollen sind, die in diesem Spiel nicht vorkommen."
                            : switch (roles.size()) {
                                case 1 -> "Du erfährst, dass die Rolle Mönch nicht für dieses Spiel ausgewählt wurde.";
                                case 2 -> "Du erfährst, dass die Rolle Mönch und die Rolle Koch nicht für dieses Spiel ausgewählt wurden.";
                                default -> "Du erfährst, dass die Rolle Mönch, die Rolle Koch und die Rolle Verwalter nicht für dieses Spiel ausgewählt wurden.";
                            };
                        assertEquals(expected, KnowledgeTextFormatter.format(game, entry).getString());
                        if (locale.equals("de_de") && !snitch && roles.size() > 1) expected = roles.size() == 2
                            ? "Du erfährst, dass folgende Rollen nicht ausgewählt wurden: Mönch und Koch."
                            : "Du erfährst, dass folgende Rollen nicht ausgewählt wurden: Mönch, Koch und Verwalter.";
                        var paragraphs = KnowledgeSentenceFormatter.format(reference, game, entry);
                        assertEquals(expected, KnowledgeSentenceFormatterTest.text(paragraphs));
                        assertEquals(roles.size() + (snitch ? 1 : 0), KnowledgeSentenceFormatterTest.actions(paragraphs).size());
                    }
                }
            }
        }
    }

    @Test
    void newStartingSourcesAndNightwatchmanRenderSentences() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = LetterTestViews.game(reference, List.of());
                var entries = List.of(
                    entry("steward_info", InformationValue.player(LetterTestViews.ALICE)),
                    entry("knight_info", InformationValue.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB))),
                    entry("noble_info", InformationValue.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB, game.selfId()))),
                    entry("shugenja_info", InformationValue.yesNo(true)),
                    entry("shugenja_info", InformationValue.yesNo(false)),
                    entry("nightwatchman_info", InformationValue.player(LetterTestViews.ALICE)));
                for (var entry : entries) {
                    String letter = KnowledgeSentenceFormatterTest.text(KnowledgeSentenceFormatter.format(reference, game, entry));
                    assertFalse(letter.contains("letter.veiled."));
                    assertFalse(letter.contains("knowledge.veiled."));
                    assertTrue(letter.endsWith("."));
                    assertEquals(letter, KnowledgeTextFormatter.format(game, entry).getString());
                }
            }
        }
    }

    private static KnowledgeView entry(String source, InformationValue value) {
        return new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), value, source, 0, MatchPhase.STARTING);
    }
}
