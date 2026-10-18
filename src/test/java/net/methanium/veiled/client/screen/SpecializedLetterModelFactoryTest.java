package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.network.view.FinalPlayerView;
import net.methanium.veiled.network.view.GameResultView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PublicMatchParametersView;
import org.junit.jupiter.api.Test;

class SpecializedLetterModelFactoryTest {
    @Test
    void contractOpensWithVisibilityAndConfirmationSettingsInsteadOfRosterRules() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                for (boolean publicContract : List.of(false, true)) {
                    for (boolean confirmation : List.of(false, true)) {
                        var base = LetterTestViews.reference();
                        var rules = List.of(
                            new net.methanium.veiled.network.view.PublicRoleRuleView("hitman", "hitman_contract", List.of(
                                net.methanium.veiled.network.view.PublicRuleArgumentView.number("count", 2),
                                net.methanium.veiled.network.view.PublicRuleArgumentView.translation("visibility",
                                    "letter.veiled.roster.visibility." + (publicContract ? "public" : "private")))),
                            new net.methanium.veiled.network.view.PublicRoleRuleView("hitman", "hitman_progress", List.of(
                                net.methanium.veiled.network.view.PublicRuleArgumentView.translation("mode",
                                    "letter.veiled.roster.setting." + (confirmation ? "enabled" : "disabled")))));
                        var reference = new net.methanium.veiled.network.view.BookReferenceView(base.revision(), base.baseRoster(),
                            List.of("hitman", "chef"), List.of(), rules, base.roles());
                        var letters = LetterModelFactory.build(reference, game("hitman", List.of("chef"), List.of()));
                        var contract = letters.stream().filter(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT).findFirst().orElseThrow();
                        String header = KnowledgeSentenceFormatterTest.text(List.of(contract.paragraphs().getFirst()));
                        String expected = locale.equals("en_us")
                            ? "This contract is " + (publicContract ? "public" : "private") + ". Target confirmation "
                                + (confirmation ? "will be given" : "won't be given") + "."
                            : "Dieser Auftrag ist " + (publicContract ? "öffentlich" : "privat") + ". Zielbestätigungen "
                                + (confirmation ? "werden gegeben" : "werden nicht gegeben") + ".";
                        assertEquals(expected, header);
                        var roster = letters.stream().filter(letter -> letter.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
                        assertEquals(4, roster.paragraphs().size());
                    }
                }
            }
        }
    }

    @Test
    void hitmanContractUsesOnlyProjectedPrivateTargetsAndIsNotDuplicatedInIdentity() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var game = game("hitman", List.of("chef", "monk"), List.of("monk"));
                var letters = LetterModelFactory.build(reference, game);
                var contract = letters.stream().filter(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT).findFirst().orElseThrow();
                assertEquals(List.of(new LetterAction.OpenRole("chef"), new LetterAction.OpenRole("monk"), new LetterAction.OpenRole("monk")),
                    KnowledgeSentenceFormatterTest.actions(contract.paragraphs()));
                var role = letters.getFirst();
                assertEquals(List.of(new LetterAction.OpenRole("hitman")), KnowledgeSentenceFormatterTest.actions(role.paragraphs()));
                assertEquals(2, role.paragraphs().size());
                assertTrue(KnowledgeSentenceFormatterTest.text(role.paragraphs()).contains(
                    locale.equals("en_us") ? "Victory condition:" : "Siegbedingung:"));
                assertFalse(LetterModelFactory.build(reference, game("hitman", List.of(), List.of())).stream()
                    .anyMatch(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT));
                // Even accidentally projected target fields cannot grant a different apparent role a contract.
                assertFalse(LetterModelFactory.build(reference, game("chef", List.of("monk"), List.of())).stream()
                    .anyMatch(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT));
            }
        }
    }

    @Test
    void hydraInstructionsRequireApparentHydraNotPossibleRoleOrAccompliceMembership() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var letters = LetterModelFactory.build(reference, game("hydra", List.of(), List.of()));
            var hydra = letters.stream().filter(letter -> letter.kind() == LetterKind.HYDRA).findFirst().orElseThrow();
            assertEquals(1, hydra.paragraphs().size());
            assertFalse(KnowledgeSentenceFormatterTest.text(hydra.paragraphs()).contains("ability.veiled"));
            for (String role : List.of("chef", "witch")) {
                assertFalse(LetterModelFactory.build(reference, game(role, List.of(), List.of())).stream()
                    .anyMatch(letter -> letter.kind() == LetterKind.HYDRA));
            }
        }
    }

    @Test
    void summaryRequiresResultAndRetainsTransformationAndSurvivalDetailsAfterLiveViewClears() throws Exception {
        try (var ignored = new LetterTranslations("en_us")) {
            var reference = LetterTestViews.reference();
            var result = new GameResultView("GOOD", "test", "screen.veiled.result.title", List.of(
                new FinalPlayerView(LetterTestViews.ALICE, "Alice", "chef", "imp", false)));
            var letters = LetterModelFactory.build(reference, null, result);
            assertEquals(List.of(LetterKind.ROSTER, LetterKind.SUMMARY), letters.stream().map(LetterModel::kind).toList());
            String text = KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs());
            assertTrue(text.contains("Alice"));
            assertTrue(text.contains("Chef"));
            assertTrue(text.contains("Imp"));
            assertTrue(text.contains(net.minecraft.network.chat.Component.translatable("status.veiled.dead").getString()));
            assertFalse(LetterModelFactory.build(reference, game("chef", List.of(), List.of())).stream()
                .anyMatch(letter -> letter.kind() == LetterKind.SUMMARY));
        }
    }

    private static PlayerGameView game(String roleId, List<String> targets, List<String> completed) {
        var reference = LetterTestViews.reference();
        var apparent = reference.roles().stream().filter(role -> role.id().equals(roleId)).findFirst().orElseThrow();
        var base = LetterTestViews.game(reference, List.of(), apparent);
        return new PlayerGameView(base.matchId(), base.selfId(), base.phase(), base.round(), base.ticksRemaining(),
            base.ownRole(), List.of("screen.veiled.result.title"), base.alive(), base.nightReady(), base.deadYesVotesRemaining(),
            base.abilities(), base.prompts(), base.knowledge(), base.badTeamMembers(), base.players(), base.publicActions(),
            base.publicRoster(), new PublicMatchParametersView(List.of(), List.of("chef")), base.requiredPosition(), base.nomination(),
            base.earlyEndVote(), base.tableLayout(), base.meeting(), base.vote(), base.clientTiming(), null, targets, completed, -1);
    }
}
