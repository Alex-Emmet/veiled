package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.information.InformationSubject;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.information.InformationValue;
import net.methanium.veiled.game.information.ObservationType;
import net.methanium.veiled.network.view.KnowledgeView;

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
                "The base roster uses 5 x Villagers, 0 x Burdeners, 1 x Accomplice and 1 x Instigator."));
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
                    var roster = new net.methanium.veiled.network.view.BookReferenceView(reference.revision(),
                        new net.methanium.veiled.network.view.RosterConfigurationView(count, count, count, count),
                        List.of(), List.of(), reference.roles());
                    String text = KnowledgeSentenceFormatterTest.text(LetterModelFactory.build(roster, null).getFirst().paragraphs());
                    String expected = locale.equals("en_us")
                        ? count + (count == 1 ? " x Villager, 1 x Burdener, 1 x Accomplice and 1 x Instigator." : " x Villagers, " + count + " x Burdeners, " + count + " x Accomplices and " + count + " x Instigators.")
                        : count + (count == 1 ? " x Dorfbewohner, 1 x Belaster, 1 x Komplizen und 1 x Anstifter." : " x Dorfbewohnern, " + count + " x Belastern, " + count + " x Komplizen und " + count + " x Anstiftern.");
                    assertTrue(text.endsWith(expected), text);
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
            var drunk = new net.methanium.veiled.game.role.RoleInstance(net.methanium.veiled.game.role.RoleRegistry.get("drunk"));
            drunk.setApparentDefinition(net.methanium.veiled.game.role.RoleRegistry.get("chef"));
            var apparent = net.methanium.veiled.network.RoleViewProjector.project(drunk.apparentDefinition());
            assertEquals("drunk", drunk.definition().id());
            var initial = LetterModelFactory.build(reference, LetterTestViews.game(reference, List.of(starting), apparent));
            assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER), initial.stream().map(LetterModel::kind).toList());
            var letters = LetterModelFactory.build(reference, LetterTestViews.game(reference, List.of(starting, night), apparent));
            assertEquals(3, letters.size());
            assertEquals("You are the Chef.", KnowledgeSentenceFormatterTest.text(List.of(letters.getFirst().paragraphs().getFirst())));
            assertEquals(List.of(new LetterAction.OpenRole("chef")), KnowledgeSentenceFormatterTest.actions(letters.getFirst().paragraphs()));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.getFirst().paragraphs()).contains("7"));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs()).contains("night 2"));
            assertTrue(KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs()).contains("0"));
        }
    }
}
