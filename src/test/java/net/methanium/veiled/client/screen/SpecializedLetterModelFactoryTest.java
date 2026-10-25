package net.methanium.veiled.client.screen;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import net.methanium.veiled.network.view.BookReferenceView;
import net.methanium.veiled.network.view.FinalPlayerView;
import net.methanium.veiled.network.view.GameResultView;
import net.methanium.veiled.network.view.PlayerGameView;
import net.methanium.veiled.network.view.PublicMatchParametersView;
import net.methanium.veiled.network.view.PublicRoleRuleView;
import net.methanium.veiled.network.view.PublicRuleArgumentView;
import org.junit.jupiter.api.Test;

class SpecializedLetterModelFactoryTest {
    @Test
    void contractsUseLocalizedVisibilityTargetsAndPrivateProgressInBothModes() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                for (boolean publicContract : List.of(false, true)) {
                    for (boolean confirmation : List.of(false, true)) {
                        var reference = hitmanReference(publicContract, confirmation);
                        var publicTargets = publicContract ? List.of("chef", "monk") : List.<String>of();
                        var letters = LetterModelFactory.build(reference,
                            game("hitman", List.of("chef", "monk"), List.of("monk"), publicTargets));
                        var contract = letters.stream().filter(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT).findFirst().orElseThrow();
                        String header = KnowledgeSentenceFormatterTest.text(List.of(contract.paragraphs().getFirst()));
                        String expected = locale.equals("en_us")
                            ? (publicContract ? "If the Hitman is in play, their contract is: Chef and Monk" : "This contract is private.")
                            : (publicContract ? "Falls der Auftragskiller im Spiel ist, lautet sein Auftrag: Koch und Mönch" : "Dieser Auftrag ist privat.");
                        assertEquals(expected, header);
                        if (!publicContract) {
                            assertEquals(locale.equals("en_us") ? "Your contract roles are: Chef and Monk" : "Deine Auftragsrollen sind: Koch und Mönch",
                                KnowledgeSentenceFormatterTest.text(List.of(contract.paragraphs().get(1))));
                        }
                        String settings = locale.equals("en_us")
                            ? "Target confirmation " + (confirmation ? "will be given" : "won't be given") + "."
                            : "Zielbestätigungen " + (confirmation ? "werden gegeben" : "werden nicht gegeben") + ".";
                        assertEquals(settings, KnowledgeSentenceFormatterTest.text(List.of(contract.paragraphs().get(publicContract ? 1 : 2))));
                        assertEquals(locale.equals("en_us") ? "Completed contract roles: Monk" : "Abgeschlossene Auftragsrollen: Mönch",
                            KnowledgeSentenceFormatterTest.text(List.of(contract.paragraphs().getLast())));
                        assertEquals(List.of(new LetterAction.OpenRole("chef"), new LetterAction.OpenRole("monk"), new LetterAction.OpenRole("monk")),
                            KnowledgeSentenceFormatterTest.actions(contract.paragraphs()));
                        var roster = letters.stream().filter(letter -> letter.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
                        String rosterText = KnowledgeSentenceFormatterTest.text(roster.paragraphs());
                        String privateNotice = locale.equals("en_us") ? "If the Hitman is in play, their contract is private."
                            : "Falls der Auftragskiller im Spiel ist, ist sein Auftrag privat.";
                        assertEquals(!publicContract, rosterText.contains(privateNotice));
                        assertTrue(rosterText.contains(locale.equals("en_us")
                            ? "the Hitman receives private contract-progress updates: " + (confirmation ? "enabled" : "disabled")
                            : "private Fortschrittsmeldungen zum Auftrag: " + (confirmation ? "aktiviert" : "deaktiviert")), rosterText);
                        assertEquals(publicContract ? 4 : 5, roster.paragraphs().size());
                        var role = letters.getFirst();
                        assertEquals(List.of(new LetterAction.OpenRole("hitman")), KnowledgeSentenceFormatterTest.actions(role.paragraphs()));
                        assertEquals(2, role.paragraphs().size());
                    }
                }
            }
        }
    }

    @Test
    void publicContractDoesNotRevealHitmanSelectionOrPrivateInformation() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var base = hitmanReference(true, true);
                var reference = new BookReferenceView(base.revision(), base.baseRoster(), base.availableRoleIds(),
                    List.of("chef", "monk"), base.publicRoleRules(), base.roles());
                var targets = List.of("chef", "monk");
                var hitman = LetterModelFactory.build(reference, game("hitman", List.of("imp"), List.of("monk"), targets))
                    .stream().filter(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT).findFirst().orElseThrow();
                // No private projection models an absent Hitman. Stray private fields must not change another player's letter.
                for (var privateTargets : List.of(List.<String>of(), List.of("imp"))) {
                    var completed = privateTargets.isEmpty() ? List.<String>of() : List.of("monk");
                    var letters = LetterModelFactory.build(reference, game("chef", privateTargets, completed, targets));
                    var contract = letters.stream().filter(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT).findFirst().orElseThrow();
                    assertEquals(1, contract.paragraphs().size());
                    assertEquals(KnowledgeSentenceFormatterTest.text(List.of(hitman.paragraphs().getFirst())),
                        KnowledgeSentenceFormatterTest.text(contract.paragraphs()));
                    assertEquals(List.of(new LetterAction.OpenRole("chef"), new LetterAction.OpenRole("monk")),
                        KnowledgeSentenceFormatterTest.actions(contract.paragraphs()));
                    var roster = letters.stream().filter(letter -> letter.kind() == LetterKind.ROSTER).findFirst().orElseThrow();
                    for (String target : targets) {
                        var guaranteed = roster.paragraphs().stream()
                            .filter(paragraph -> KnowledgeSentenceFormatterTest.actions(List.of(paragraph)).contains(new LetterAction.OpenRole(target)))
                            .findFirst().orElseThrow();
                        assertTrue(KnowledgeSentenceFormatterTest.text(List.of(guaranteed)).contains(
                            locale.equals("en_us") ? "guaranteed" : "garantiert"));
                    }
                    assertEquals(4, roster.paragraphs().size());
                }
            }
        }
    }

    @Test
    void privateContractRequiresPossibleHitmanAndPrivateTargets() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = hitmanReference(false, false);
                for (var game : List.of(game("chef", List.of("monk"), List.of("monk")), game("hitman", List.of(), List.of()))) {
                    assertFalse(LetterModelFactory.build(reference, game).stream()
                        .anyMatch(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT));
                }
                String waitingRoster = KnowledgeSentenceFormatterTest.text(LetterModelFactory.build(reference, null).getFirst().paragraphs());
                assertTrue(waitingRoster.contains(locale.equals("en_us") ? "their contract is private." : "ist sein Auftrag privat."));
                var impossible = new BookReferenceView(reference.revision(), reference.baseRoster(), List.of("chef", "monk"),
                    List.of(), reference.publicRoleRules(), reference.roles());
                for (var publicTargets : List.of(List.<String>of(), List.of("chef", "monk"))) {
                    var letters = LetterModelFactory.build(impossible, game("hitman", List.of("monk"), List.of("monk"), publicTargets));
                    assertFalse(letters.stream().anyMatch(letter -> letter.kind() == LetterKind.HITMAN_CONTRACT));
                    String roster = KnowledgeSentenceFormatterTest.text(letters.get(1).paragraphs());
                    assertFalse(roster.contains(locale.equals("en_us") ? "Hitman" : "Auftragskiller"), roster);
                }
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
                new FinalPlayerView(LetterTestViews.ALICE, "Alice", "chef", "imp", false)), List.of(
                    new net.methanium.veiled.game.presentation.PublicDeathAnnouncement("splash.veiled.public_death.single", "Bob")), List.of());
            var letters = LetterModelFactory.build(reference, null, result);
            assertEquals(List.of(LetterKind.ROSTER, LetterKind.SUMMARY), letters.stream().map(LetterModel::kind).toList());
            String text = KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs());
            assertTrue(text.contains("Alice"));
            assertTrue(text.contains("Chef"));
            assertTrue(text.contains("Imp"));
            assertTrue(text.contains("Bob died"));
            assertTrue(text.contains(net.minecraft.network.chat.Component.translatable("status.veiled.dead").getString()));
            var roleSpans = letters.getLast().paragraphs().stream().flatMap(paragraph -> paragraph.spans().stream())
                .filter(span -> span.action() instanceof LetterAction.OpenRole).toList();
            assertEquals(List.of(new LetterAction.OpenRole("chef"), new LetterAction.OpenRole("imp")),
                roleSpans.stream().map(LetterSpan::action).toList());
            assertTrue(roleSpans.stream().allMatch(span -> span.text().getStyle().isUnderlined()));
            assertTrue(roleSpans.stream().allMatch(span -> span.text().getStyle().getHoverEvent() != null));
            assertNotEquals(roleSpans.get(0).text().getStyle().getColor(), roleSpans.get(1).text().getStyle().getColor());
            var unchanged = LetterModelFactory.build(reference, null, new GameResultView("GOOD", "test", "screen.veiled.result.title",
                List.of(new FinalPlayerView(LetterTestViews.ALICE, "Alice", "chef", "chef", true)), List.of(), List.of())).getLast();
            assertEquals(List.of(new LetterAction.OpenRole("chef")), KnowledgeSentenceFormatterTest.actions(unchanged.paragraphs()));
            assertFalse(LetterModelFactory.build(reference, game("chef", List.of(), List.of())).stream()
                .anyMatch(letter -> letter.kind() == LetterKind.SUMMARY));
        }
    }

    private static PlayerGameView game(String roleId, List<String> targets, List<String> completed) {
        return game(roleId, targets, completed, List.of());
    }

    private static PlayerGameView game(String roleId, List<String> targets, List<String> completed, List<String> publicTargets) {
        var reference = LetterTestViews.reference();
        var apparent = reference.roles().stream().filter(role -> role.id().equals(roleId)).findFirst().orElseThrow();
        var base = LetterTestViews.game(reference, List.of(), apparent);
        return new PlayerGameView(base.matchId(), base.selfId(), base.phase(), base.round(), base.ticksRemaining(),
            base.ownRole(), List.of("screen.veiled.result.title"), base.alive(), base.nightReady(), base.deadYesVotesRemaining(),
            base.abilities(), base.prompts(), base.knowledge(), base.badTeamMembers(), base.players(), base.publicActions(),
            base.publicRoster(), new PublicMatchParametersView(List.of(), publicTargets), base.requiredPosition(), base.nomination(),
            base.earlyEndVote(), base.tableLayout(), base.meeting(), base.vote(), base.clientTiming(), null, targets, completed, -1, base.publicDeclarations());
    }

    private static BookReferenceView hitmanReference(boolean publicContract, boolean confirmation) {
        var base = LetterTestViews.reference();
        var rules = List.of(
            new PublicRoleRuleView("hitman", "hitman_contract", List.of(
                PublicRuleArgumentView.number("count", 2),
                PublicRuleArgumentView.translation("visibility", "letter.veiled.roster.visibility." + (publicContract ? "public" : "private")))),
            new PublicRoleRuleView("hitman", "hitman_progress", List.of(
                PublicRuleArgumentView.translation("mode", "letter.veiled.roster.setting." + (confirmation ? "enabled" : "disabled")))));
        return new BookReferenceView(base.revision(), base.baseRoster(), List.of("hitman", "chef", "monk"), List.of(), rules, base.roles());
    }
}
