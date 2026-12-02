package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterParagraph;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;
import net.methanium.veiled.client.screen.book.reference.KnowledgeTextFormatter;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.PlayerRoleValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;

class KnowledgeSentenceFormatterTest {
    @Test
    void everyCurrentSourceAcceptsItsDeliveredShapeInBothLanguages() throws Exception {
        Map<String, InformationValue> readings = Map.ofEntries(
            Map.entry("instigator_safe_claims", InformationValue.roles(List.of("monk"))),
            Map.entry("snitch_safe_claims", InformationValue.roles(List.of("chef"))),
            Map.entry("snitch_identity", InformationValue.player(LetterTestViews.BOB)),
            Map.entry("prosecutor_target", InformationValue.player(LetterTestViews.BOB)),
            Map.entry("washerwoman_info", InformationValue.candidateRole(List.of(LetterTestViews.ALICE, LetterTestViews.BOB), "chef")),
            Map.entry("librarian_info", InformationValue.candidateNoMatch()),
            Map.entry("investigator_info", InformationValue.candidateRole(List.of(LetterTestViews.ALICE, LetterTestViews.BOB), "baron")),
            Map.entry("chef_info", InformationValue.integer(0)),
            Map.entry("grandmother_setup", InformationValue.playerRoles(List.of(new PlayerRoleValue(LetterTestViews.BOB, "chef")))),
            Map.entry("clockmaker_info", InformationValue.integer(1)),
            Map.entry("godfather_info", InformationValue.roles(List.of("drunk"))),
            Map.entry("empath_info", InformationValue.integer(2)),
            Map.entry("undertaker_info", InformationValue.role("chef")),
            Map.entry("oracle_info", InformationValue.integer(3)),
            Map.entry("town_crier_info", InformationValue.yesNo(true)),
            Map.entry("flowergirl_info", InformationValue.yesNo(false)),
            Map.entry("coroner_info", InformationValue.yesNo(true)),
            Map.entry("spy_grimoire", InformationValue.grimoire(List.of())),
            Map.entry("juggler_result", InformationValue.integer(4)),
            Map.entry("fortune_teller_info", InformationValue.yesNo(false)),
            Map.entry("dreamer_info", InformationValue.roles(List.of("chef", "imp"))),
            Map.entry("ravenkeeper_info", InformationValue.role("imp")),
            Map.entry("sage_info", InformationValue.players(List.of(LetterTestViews.ALICE, LetterTestViews.BOB))));
        var reference = LetterTestViews.reference();
        var game = LetterTestViews.game(reference, List.of());
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                for (var reading : readings.entrySet()) {
                    var entry = entry(reading.getKey(), reading.getValue());
                    var formatted = KnowledgeSentenceFormatter.format(reference, game, entry);
                    String sentence = text(formatted);
                    assertFalse(sentence.isBlank(), reading.getKey());
                    assertFalse(sentence.contains("letter.veiled."), reading.getKey());
                    assertFalse(sentence.contains("[["), reading.getKey());
                    var presentation = net.methanium.veiled.game.knowledge.information.value.InformationPresentations.require(reading.getKey());
                    if (presentation.deliveryTiming() == net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.NEXT_MORNING) {
                        assertTrue(sentence.contains(locale.equals("en_us") ? "night 2" : "Nacht 2"), reading.getKey());
                    }
                    assertThrows(IllegalArgumentException.class, () -> KnowledgeSentenceFormatter.format(reference, game,
                        entry(reading.getKey(), InformationValue.text("wrong shape"))));
                }
                var dreamer = KnowledgeSentenceFormatter.format(reference, game, entry("dreamer_info", readings.get("dreamer_info")));
                assertEquals(List.of(new LetterAction.OpenRole("chef"), new LetterAction.OpenRole("imp")), actions(dreamer));
                for (String source : List.of("undertaker_info", "ravenkeeper_info")) {
                    assertTrue(text(KnowledgeSentenceFormatter.format(reference, game, entry(source, readings.get(source)))).contains("Bob"));
                }
                assertInstanceOf(LetterAction.OpenGrimoire.class, actions(KnowledgeSentenceFormatter.format(reference, game,
                    entry("spy_grimoire", readings.get("spy_grimoire")))).getFirst());
                for (String source : List.of("town_crier_info", "flowergirl_info", "coroner_info", "fortune_teller_info")) {
                    assertNotEquals(text(KnowledgeSentenceFormatter.format(reference, game, entry(source, InformationValue.yesNo(true)))),
                        text(KnowledgeSentenceFormatter.format(reference, game, entry(source, InformationValue.yesNo(false)))));
                }
                assertThrows(IllegalArgumentException.class, () -> KnowledgeSentenceFormatter.format(reference, game,
                    entry("unknown_info", InformationValue.yesNo(true))));
            }
        }
    }

    @Test
    void reorderedArgumentsRetainIndependentActionsAndTermTooltips() {
        var reference = LetterTestViews.reference();
        var paragraph = LetterTextTemplate.parse("[[arg:second]] then [[term:registration|registered]] as [[arg:first]].",
            Map.of("first", LetterText.role(reference, "chef"), "second", LetterText.role(reference, "imp")));
        assertEquals(List.of(new LetterAction.OpenRole("imp"), new LetterAction.OpenRole("chef")), actions(List.of(paragraph)));
        assertTrue(paragraph.spans().stream().anyMatch(span -> span.text().getString().equals("registered")
            && span.text().getStyle().getHoverEvent() != null));
        assertThrows(IllegalArgumentException.class, () -> LetterTextTemplate.parse("[[arg:missing]]", Map.of()));
    }

    @Test
    void germanCandidateReadingsDescribeRegistrationRatherThanTrueIdentity() throws Exception {
        try (var ignored = new LetterTranslations("de_de")) {
            var reference = LetterTestViews.reference();
            var game = LetterTestViews.game(reference, List.of());
            var candidate = entry("washerwoman_info", InformationValue.candidateRole(
                List.of(LetterTestViews.ALICE, LetterTestViews.BOB), "chef"));
            assertEquals("Entweder Alice oder Bob gilt als Koch", KnowledgeTextFormatter.format(game, candidate).getString());
            assertEquals("Deine Startinformation besagt, dass entweder Alice oder Bob als Koch gilt.",
                text(KnowledgeSentenceFormatter.format(reference, game, candidate)));
            var noMatch = entry("librarian_info", InformationValue.candidateNoMatch());
            String reading = KnowledgeTextFormatter.format(game, noMatch).getString();
            assertEquals("Für diese Information gilt niemand als passende Rolle", reading);
            assertFalse(reading.contains("ist im Spiel"));
            String letter = text(KnowledgeSentenceFormatter.format(reference, game, noMatch));
            assertTrue(letter.contains("niemand als"));
            assertTrue(letter.contains("gilt"));
            assertFalse(letter.contains("ist im Spiel"));
        }
    }

    @Test
    void copiedInformationUsesItsDeclaredSourceLabel() throws Exception {
        var reference = LetterTestViews.reference();
        var game = LetterTestViews.game(reference, List.of());
        var session = net.methanium.veiled.game.fixtures.TestSessionFactory.createLaterNightSelection(6);
        var owner = session.players().getFirst();
        var role = session.content().role("provocateur");
        PlayerTestAccess.setRole(owner, new net.methanium.veiled.game.content.role.definition.RoleInstance(role));
        PlayerTestAccess.nextRoleGeneration(owner);
        PlayerTestAccess.clearAbilities(owner);
        for (var id : role.abilityIds()) PlayerTestAccess.addAbility(owner, session.newAbilityInstance(owner, session.content().ability(id)));
        var voter = session.players().get(1);
        net.methanium.veiled.game.fixtures.MeetingLedgerFixture.registeredMonkVote(session, owner, voter);
        voter.knowledge().add(new net.methanium.veiled.game.knowledge.information.delivery.KnowledgeEntry(ObservationType.PLAYER_ROLE,
            InformationSubject.of(session.players().get(2).id()), InformationValue.role("chef"),
            "undertaker_info", 0, MatchPhase.NIGHT_RESOLUTION));
        var ability = owner.abilities().stream().filter(value -> value.definition().id().equals("provocateur_copy_report"))
            .findFirst().orElseThrow();
        var result = session.executeTriggered(new net.methanium.veiled.game.mechanics.ability.definition.AbilityIntent(owner.id(),
            ability.instanceId(), new net.methanium.veiled.game.mechanics.ability.target.AbilityTarget.NoTarget()),
            new net.methanium.veiled.game.mechanics.event.GameEvent.MorningStarted(1));
        assertTrue(result.successful());
        assertEquals(1, result.effects().observations().size());
        session.information().resolve(result.effects().observations().getFirst(),
            net.methanium.veiled.game.mechanics.ability.policy.DeliveryTiming.IMMEDIATE, ability.definition().id());
        var delivered = owner.knowledge().entries().getLast();
        var entry = new KnowledgeView(delivered.type(), delivered.subject(), delivered.value(), delivered.source(),
            delivered.round(), delivered.phase());
        assertEquals(net.methanium.veiled.game.knowledge.information.value.InformationPresentations.require(delivered.source()),
            net.methanium.veiled.game.knowledge.information.value.InformationPresentations.require("provocateur_copy"));
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                String rendered = text(KnowledgeSentenceFormatter.format(reference, game, entry));
                assertTrue(rendered.contains(locale.equals("en_us") ? "Undertaker" : "Bestatter"),
                    () -> locale + ": " + rendered);
                assertFalse(rendered.contains("ability.veiled."));
                assertFalse(rendered.contains("role.veiled."));
                assertFalse(rendered.contains("InformationValue["));
                assertFalse(rendered.contains("[["));
            }
        }
    }

    private static KnowledgeView entry(String source, InformationValue value) {
        return new KnowledgeView(ObservationType.CUSTOM, new InformationSubject.Player(LetterTestViews.BOB),
            value, source, 1, MatchPhase.NIGHT_RESOLUTION);
    }

    static String text(List<LetterParagraph> paragraphs) {
        return paragraphs.stream().flatMap(paragraph -> paragraph.spans().stream()).map(span -> span.text().getString())
            .collect(java.util.stream.Collectors.joining());
    }

    static List<LetterAction> actions(List<LetterParagraph> paragraphs) {
        return paragraphs.stream().flatMap(paragraph -> paragraph.spans().stream()).map(LetterSpan::action)
            .filter(java.util.Objects::nonNull).toList();
    }
}
