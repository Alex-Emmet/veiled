package net.methanium.veiled.game.history;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.action.PublicActionRecord;
import net.methanium.veiled.game.history.outcome.MatchOutcomeRecord;
import net.methanium.veiled.game.history.output.FinalFactIndex;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.session.state.GameOutcome;
import net.methanium.veiled.game.session.state.MatchPhase;
import org.junit.jupiter.api.Test;

final class FinalHistorySnapshotTest {
    private static final UUID MATCH = new UUID(0, 1);
    private static final UUID PLAYER = new UUID(0, 2);
    private static final FactContext CONTEXT = new FactContext(1, MatchPhase.NIGHT_RESOLUTION, 3);
    private static final PhaseTransitionRecord TRANSITION =
        new PhaseTransitionRecord(MatchPhase.NIGHT_SELECTION, MatchPhase.NIGHT_RESOLUTION);

    @Test
    void frozenPrefixPreservesOrderAcrossSegmentsAndLaterAppends() {
        var ledger = new MatchLedger();
        for (int index = 0; index < 256; index++) ledger.recordFact(CONTEXT, TRANSITION);
        ledger.outcome(CONTEXT, new MatchOutcomeRecord(new GameOutcome(Team.GOOD, "rule", null), 256, List.of()));
        ledger.recordFact(CONTEXT, TRANSITION);
        var frozen = ledger.snapshot(result(256, 258, ledger.firstOutcomeFactId()), List.of());
        var cursor = frozen.facts().listIterator(255);
        assertEquals(256, cursor.next().id());
        assertEquals(257, cursor.next().id());
        assertEquals(258, cursor.next().id());
        ledger.recordFact(CONTEXT, TRANSITION);

        assertEquals(258, frozen.facts().size());
        assertEquals(259, ledger.latestFactId());
        assertSame(frozen.facts(), new FinalFactIndex(frozen.facts()).timeline());
        assertThrows(UnsupportedOperationException.class, () -> frozen.facts().clear());
        assertThrows(IllegalArgumentException.class, () -> ledger.snapshot(result(256, 259, 258), List.of()));
        assertThrows(IllegalArgumentException.class, () -> ledger.snapshot(result(256, 258, 257), List.of()));
    }

    @Test
    void publicBoundaryRetainsOnlyCommittedPublicEvents() {
        var ledger = new MatchLedger();
        var publicAction = new PublicActionRecord(1, 3, PLAYER, "public", new AbilityTarget.NoTarget());
        var hiddenAction = new PublicActionRecord(1, 3, PLAYER, "hidden", new AbilityTarget.NoTarget());
        var announcement = new PublicDeathAnnouncement(0, 1, List.of(PLAYER), "death", "Player");
        var announcements = new ArrayList<>(List.of(announcement));
        ledger.recordFact(CONTEXT, hiddenAction);
        ledger.publicAction(CONTEXT, publicAction);
        ledger.publicDeclaration(1, new PublicNoticeEffect("notice", "text"));

        var frozen = ledger.snapshot(result(0, 2, 0), announcements);
        ledger.publicAction(CONTEXT, publicAction);
        ledger.publicDeclaration(2, new PublicNoticeEffect("later", "text"));
        announcements.clear();

        assertEquals(List.of(publicAction), frozen.publicHistory().actions());
        assertEquals(List.of("notice"), frozen.publicHistory().declarations().stream()
            .map(declaration -> declaration.titleTranslationKey()).toList());
        assertEquals(List.of(announcement), frozen.publicHistory().deathAnnouncements());
        assertEquals(List.of(hiddenAction, publicAction), frozen.facts().stream().map(RecordedFact::value).toList());
    }

    @Test
    void importedFactsAreCopiedAndValidatedInOrder() {
        var fact = new RecordedFact<>(2, CONTEXT, TRANSITION);
        var imported = new ArrayList<RecordedFact<?>>(List.of(fact));
        var frozen = new FinalHistorySnapshot(result(0, 2, 0), imported);
        imported.add(new RecordedFact<>(1, CONTEXT, TRANSITION));

        assertEquals(List.of(fact), frozen.facts());
        assertThrows(IllegalArgumentException.class, () -> new FinalHistorySnapshot(result(0, 2, 0), imported));
    }

    private static FinalResultSnapshot result(long evaluatedAfter, long through, long outcome) {
        return new FinalResultSnapshot(MATCH, evaluatedAfter, through, outcome, null, List.of(), List.of(), Map.of(), null);
    }
}
