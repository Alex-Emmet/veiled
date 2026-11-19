package net.methanium.veiled.client.screen.book.workspace;

import net.methanium.veiled.game.knowledge.information.delivery.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.LetterTranslations;
import net.methanium.veiled.client.screen.LetterTestViews;
import net.methanium.veiled.client.screen.letters.model.LetterKind;
import net.methanium.veiled.client.screen.letters.model.LetterModel;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.delivery.ObservationType;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.view.gameplay.participant.BadTeamMemberView;
import net.methanium.veiled.network.view.gameplay.participant.KnowledgeView;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;

class KnowledgeLetterModelFactoryTest {
    @Test
    void projectedSourcesProduceOneDedicatedLetterInBothLanguagesRegardlessOfApparentRole() throws Exception {
        var readings = List.of(
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.roles(List.of("monk")), "instigator_safe_claims", 0, MatchPhase.STARTING),
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.of(LetterTestViews.BOB), InformationValue.roles(List.of("chef")), "snitch_safe_claims", 0, MatchPhase.STARTING),
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.player(LetterTestViews.BOB), "snitch_identity", 0, MatchPhase.STARTING),
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.roles(List.of("drunk")), "godfather_info", 0, MatchPhase.STARTING),
            new KnowledgeView(ObservationType.CUSTOM, InformationSubject.none(), InformationValue.player(LetterTestViews.BOB), "prosecutor_target", 0, MatchPhase.STARTING));
        var kinds = List.of(LetterKind.SAFE_CLAIMS, LetterKind.SAFE_CLAIMS, LetterKind.TEAM_DOSSIER, LetterKind.TEAM_DOSSIER, LetterKind.PROSECUTOR_CONTRACT);
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                for (int index = 0; index < readings.size(); index++) {
                    var entry = readings.get(index);
                    var game = LetterTestViews.game(reference, List.of(entry));
                    var letters = LetterModelFactory.build(reference, game);
                    assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER, kinds.get(index)), letters.stream().map(LetterModel::kind).toList());
                    assertEquals(KnowledgeSentenceFormatter.format(reference, game, List.of(entry)), letters.getLast().paragraphs());
                    String text = KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs());
                    assertFalse(text.contains("[["), text);
                    assertFalse(text.contains("letter.veiled."), text);
                    if (entry.source().equals("snitch_safe_claims")) assertTrue(text.contains(locale.equals("en_us") ? "Snitch" : "Spitzel"), text);
                }
                var prosecutor = reference.roles().stream().filter(role -> role.id().equals("prosecutor")).findFirst().orElseThrow();
                assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER), LetterModelFactory.build(reference,
                    LetterTestViews.game(reference, List.of(), prosecutor)).stream().map(LetterModel::kind).toList());
            }
        }
    }

    @Test
    void teammateProjectionCreatesDossierWithoutReconstructingRolesOrIncludingSelf() throws Exception {
        for (String locale : List.of("en_us", "de_de")) {
            try (var ignored = new LetterTranslations(locale)) {
                var reference = LetterTestViews.reference();
                var base = LetterTestViews.game(reference, List.of());
                var game = new PlayerGameView(base.matchId(), base.selfId(), base.phase(), base.round(), base.ticksRemaining(),
                    base.ownRole(), base.ownWinConditions(), base.alive(), base.nightReady(), base.deadYesVotesRemaining(),
                    base.abilities(), base.prompts(), base.knowledge(), List.of(
                        new BadTeamMemberView(base.selfId(), RoleArchetype.INSTIGATOR),
                        new BadTeamMemberView(LetterTestViews.BOB, RoleArchetype.ACCOMPLICE)),
                    base.players(), base.publicActions(), base.publicRoster(), base.publicParameters(), base.requiredPosition(),
                    base.nomination(), base.earlyEndVote(), base.tableLayout(), base.meeting(), base.vote(), base.clientTiming(),
                    base.result(), base.roleState().hitmanTargets(), base.roleState().hitmanCompleted(), base.roleState().hunterTrophies(), base.publicDeclarations());
                var letters = LetterModelFactory.build(reference, game);
                assertEquals(LetterKind.TEAM_DOSSIER, letters.getLast().kind());
                String text = KnowledgeSentenceFormatterTest.text(letters.getLast().paragraphs());
                assertTrue(text.contains("Bob"));
                assertFalse(text.contains("Alice"));
                assertTrue(KnowledgeSentenceFormatterTest.actions(letters.getLast().paragraphs()).isEmpty());
                assertFalse(KnowledgeSentenceFormatterTest.text(letters.getFirst().paragraphs()).contains("Bob"));
                assertEquals(List.of(LetterKind.ROLE, LetterKind.ROSTER),
                    LetterModelFactory.build(reference, base).stream().map(LetterModel::kind).toList());
            }
        }
    }
}
