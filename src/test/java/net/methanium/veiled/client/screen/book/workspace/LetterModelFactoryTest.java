package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.letters.model.LetterAction;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterSpan;
import net.methanium.veiled.client.screen.letters.model.LetterModel;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;
import net.methanium.veiled.game.content.role.definition.Team;

import net.methanium.veiled.game.knowledge.information.value.InformationSubject;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.network.projection.gameplay.RoleViewProjector;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.minecraft.network.chat.HoverEvent;

class LetterModelFactoryTest {
    @Test
    void waitingRosterOnlyUsesPublicCountsAndConfiguredRolesIncludingModifiers() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var letters = LetterModelFactory.build(reference, null);
            assertEquals(1, letters.size());
            assertEquals(LetterKind.ROSTER, letters.getFirst().kind());
            var roster = letters.getFirst();
            assertTrue(KnowledgeSentenceFormatterTest.text(roster.paragraphs()).startsWith(
                "The base roster contains 5 Villagers, 0 Burdeners, 1 Accomplice, 1 Instigator, and 0 Neutrals."));
            assertEquals(reference.availableRoleIds().stream().sorted().toList(),
                KnowledgeSentenceFormatterTest.actions(roster.paragraphs()).stream()
                    .map(action -> ((LetterAction.OpenRole) action).roleId()).sorted().toList());
        }
    }

    @Test
    void rosterCountsUseLocalizedSingularAndPluralForms() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                for (int count : List.of(0, 1, 2)) {
                    var roster = new net.methanium.veiled.network.view.reference.BookReferenceView(reference.revision(),
                        new net.methanium.veiled.network.view.setup.roster.RosterConfigurationView(count, count, count, count),
                        List.of(), List.of(), List.of(), reference.roles());
                    String text = KnowledgeSentenceFormatterTest.text(LetterModelFactory.build(roster, null).getFirst().paragraphs());
                    String expected = locale.equals("en_us")
                        ? count + (count == 1 ? " Villager, 1 Burdener, 1 Accomplice, 1 Instigator, and 0 Neutrals." : " Villagers, " + count + " Burdeners, " + count + " Accomplices, " + count + " Instigators, and 0 Neutrals.")
                        : count + (count == 1 ? " Dorfbewohner, 1 Belaster, 1 Komplizen, 1 Anstifter und 0 Neutralen." : " Dorfbewohnern, " + count + " Belastern, " + count + " Komplizen, " + count + " Anstiftern und 0 Neutralen.");
                    assertTrue(text.endsWith(expected), text);
                }
            }
        }
    }

    @Test
    void hydraExecutionRevealUsesHydraLetter() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var reveal = new KnowledgeView(ObservationType.PLAYER_ROLE, InformationSubject.of(LetterTestViews.BOB),
                    InformationValue.role("hydra"), "hydra_execution_reveal", 1, MatchPhase.MEETING);
                var game = LetterTestViews.game(reference, List.of(reveal));
                var letters = assertDoesNotThrow(() -> LetterModelFactory.build(reference, game));
                var information = letters.getLast();
                assertEquals(LetterKind.HYDRA, information.kind());
                String expected = locale.equals("en_us")
                    ? "After the execution, Bob was publicly revealed as Hydra."
                    : "Nach der Hinrichtung wurde Bob öffentlich als Hydra enthüllt.";
                assertEquals(expected, KnowledgeSentenceFormatterTest.text(information.paragraphs()));
                assertEquals(List.of(new LetterAction.OpenRole("hydra")),
                    KnowledgeSentenceFormatterTest.actions(information.paragraphs()));
            }
        }
    }

    @Test
    void roleSpanIsPersistentlyActionable() {
        var reference = LetterTestViews.reference();
        LetterSpan span = LetterText.role(reference, "monk");
        assertInstanceOf(LetterAction.OpenRole.class, span.action());
        assertTrue(span.text().getStyle().isUnderlined());
    }

    @Test
    void personalLetterUsesTheGoonsProjectedTeam() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var goon = RoleViewProjector.project(RoleRegistry.get("goon"), Team.GOOD);
            var game = LetterTestViews.game(reference, List.of(), goon);
            var role = LetterModelFactory.build(reference, game).getFirst();
            var action = new LetterAction.OpenRole("goon");
            var span = role.paragraphs().getFirst().spans().stream()
                .filter(candidate -> action.equals(candidate.action())).findFirst().orElseThrow();

            assertTrue(span.text().getStyle().isUnderlined());
            assertEquals("Neutral · Good\nClick to open this role in the book.", roleTooltip(span));
            assertEquals("Neutral · Neutral\nClick to open this role in the book.", roleTooltip(LetterText.role(reference, "goon")));
        }
    }

    @Test
    void sameRoleWithADifferentTeamChangesThePersonalLetterRevision() {
        var reference = LetterTestViews.reference();
        var goon = RoleRegistry.get("goon");
        var neutral = LetterTestViews.game(reference, List.of(), RoleViewProjector.project(goon));
        var recruited = LetterTestViews.game(reference, List.of(), RoleViewProjector.project(goon, Team.GOOD));

        assertEquals(neutral.ownRole().id(), recruited.ownRole().id());
        assertNotEquals(roleSemantic(neutral), roleSemantic(recruited));
    }

    private static String roleTooltip(LetterSpan span) {
        return assertInstanceOf(HoverEvent.ShowText.class, span.text().getStyle().getHoverEvent()).value().getString();
    }

    private static Object roleSemantic(PlayerGameView game) {
        return LetterSemanticProjector.capture(game).get(game.matchId() + ":role").semantic();
    }

    @Test
    void martyrAndDemagoguePublicRulesExposeActionableOwnerSpans() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var base = LetterTestViews.reference();
            var values = net.methanium.veiled.game.fixtures.PublicRoleRulesFixture.values(java.util.Map.of());
            var reference = new net.methanium.veiled.network.view.reference.BookReferenceView(base.revision(), base.baseRoster(),
                List.of("chef", "baron", "godfather", "imp", "martyr", "demagogue"), List.of(),
                net.methanium.veiled.network.projection.reference.PublicRuleProjector.project(net.methanium.veiled.game.content.core.roles.policies.CoreRolePublicRules.resolve(values)), base.roles());
            var letters = LetterModelFactory.build(reference, null);
            var roster = letters.stream().filter(letter -> letter.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
            var openRoles = KnowledgeSentenceFormatterTest.actions(roster.paragraphs()).stream()
                .map(action -> ((LetterAction.OpenRole) action).roleId()).toList();
            assertTrue(openRoles.contains("martyr"), openRoles.toString());
            assertTrue(openRoles.contains("demagogue"), openRoles.toString());
        }
    }

    @Test
    void waitingRosterIncludesConfiguredPublicRoleRules() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var base = LetterTestViews.reference();
            var reference = new net.methanium.veiled.network.view.reference.BookReferenceView(base.revision(), base.baseRoster(),
                java.util.stream.Stream.concat(base.availableRoleIds().stream(), java.util.stream.Stream.of("martyr"))
                    .distinct().sorted().toList(), base.guaranteedRoleIds(),
                List.of(new net.methanium.veiled.network.view.reference.PublicRoleRuleView("martyr", "martyr_day",
                    List.of(net.methanium.veiled.network.view.reference.PublicRuleArgumentView.number("day", 3)))), base.roles());
            var letters = LetterModelFactory.build(reference, null);
            assertEquals(1, letters.size());
            String text = KnowledgeSentenceFormatterTest.text(letters.getFirst().paragraphs());
            assertTrue(text.contains("If the Martyr is in play, being executed on or after Day 3 causes Evil to win."));
            assertTrue(KnowledgeSentenceFormatterTest.actions(letters.getFirst().paragraphs())
                .contains(new LetterAction.OpenRole("martyr")));
        }
    }

    @Test
    void hunterSnitchNoticeIsConditionalAndOnlyComesFromPublicRules() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var base = LetterTestViews.reference();
                for (boolean guaranteed : List.of(false, true)) {
                    var rule = new net.methanium.veiled.network.view.reference.PublicRoleRuleView("hunter", "hunter_snitch",
                        List.of(net.methanium.veiled.network.view.reference.PublicRuleArgumentView.role("snitch", "snitch")));
                    var reference = new net.methanium.veiled.network.view.reference.BookReferenceView(base.revision(), base.baseRoster(),
                        List.of("hunter", "snitch"), guaranteed ? List.of("hunter") : List.of(), List.of(rule), base.roles());
                    String expected = locale.equals("en_us") ? "If the Hunter and Snitch are both in play"
                        : "Sind der Jäger und der Spitzel beide im Spiel";
                    var roster = LetterModelFactory.build(reference, null).getFirst();
                    assertTrue(KnowledgeSentenceFormatterTest.text(roster.paragraphs()).contains(expected));
                    var paragraph = roster.paragraphs().stream().filter(value ->
                        KnowledgeSentenceFormatterTest.text(List.of(value)).contains(expected)).findFirst().orElseThrow();
                    assertEquals(List.of(new LetterAction.OpenRole("hunter"), new LetterAction.OpenRole("snitch")),
                        KnowledgeSentenceFormatterTest.actions(List.of(paragraph)));
                    var without = new net.methanium.veiled.network.view.reference.BookReferenceView(reference.revision(), reference.baseRoster(),
                        reference.availableRoleIds(), reference.guaranteedRoleIds(), List.of(), reference.roles());
                    for (var view : java.util.Arrays.asList(null, LetterTestViews.game(without, List.of()))) {
                        var letters = LetterModelFactory.build(without, view);
                        var noNotice = letters.stream().filter(letter -> letter.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
                        assertFalse(KnowledgeSentenceFormatterTest.text(noNotice.paragraphs()).contains(expected));
                    }
                }
            }
        }
    }


    @Test
    void personalLetterUsesApparentOwnRoleAndSeparatesStartingFromLaterKnowledge() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var starting = new KnowledgeView(ObservationType.COUNT_RESULT, new InformationSubject.None(), InformationValue.integer(7),
                "chef_info", 0, MatchPhase.STARTING);
            var night = new KnowledgeView(ObservationType.COUNT_RESULT, new InformationSubject.None(), InformationValue.integer(0),
                "empath_info", 1, MatchPhase.NIGHT_RESOLUTION);
            var drunk = new net.methanium.veiled.game.content.role.definition.RoleInstance(net.methanium.veiled.game.content.role.definition.RoleRegistry.get("drunk"));
            drunk.setApparentDefinition(net.methanium.veiled.game.content.role.definition.RoleRegistry.get("chef"));
            var apparent = net.methanium.veiled.network.projection.gameplay.RoleViewProjector.project(drunk.apparentDefinition());
            assertEquals("drunk", drunk.definition().id());
            var initial = LetterModelFactory.build(reference, LetterTestViews.game(reference, List.of(starting), apparent));
            assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER, LetterKind.INITIAL_INFORMATION), initial.stream().map(LetterModel::kind).toList());
            var letters = LetterModelFactory.build(reference, LetterTestViews.game(reference, List.of(starting, night), apparent));
            assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER, LetterKind.INITIAL_INFORMATION, LetterKind.ROLE_INFORMATION),
                letters.stream().map(LetterModel::kind).toList());
            assertEquals("You are the Chef.", KnowledgeSentenceFormatterTest.text(List.of(letters.getFirst().paragraphs().getFirst())));
            assertEquals(List.of(new LetterAction.OpenRole("chef")), KnowledgeSentenceFormatterTest.actions(letters.getFirst().paragraphs()));
            var apparentSpan = letters.getFirst().paragraphs().getFirst().spans().stream()
                .filter(span -> span.action() instanceof LetterAction.OpenRole).findFirst().orElseThrow();
            assertEquals("Villager · Good\nClick to open this role in the book.", roleTooltip(apparentSpan));
            assertFalse(KnowledgeSentenceFormatterTest.text(letters.getFirst().paragraphs()).contains("7"));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.get(2).paragraphs()).contains("7"));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs()).contains("night 2"));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs()).contains("0"));
        }
    }
}
