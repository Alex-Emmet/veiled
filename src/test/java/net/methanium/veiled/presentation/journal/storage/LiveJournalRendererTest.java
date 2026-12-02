package net.methanium.veiled.presentation.journal.storage;

import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.content.role.roster.model.RosterCounts;
import net.methanium.veiled.game.history.FactContext;
import net.methanium.veiled.game.history.RecordedFact;
import net.methanium.veiled.game.history.meeting.VoteOutcomeRecord;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch.*;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticEpisode;
import net.methanium.veiled.game.knowledge.information.lunatic.LunaticPresentedIdentity;
import net.methanium.veiled.game.knowledge.information.value.InformationSubject;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.meeting.board.BoardEntry;
import net.methanium.veiled.game.mechanics.meeting.board.BoardUpdate;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.presentation.journal.render.EnglishCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class LiveJournalRendererTest {
    @Test void workerPreservesLegacyTextOrderingAndDeduplicationFromFrozenInput(@TempDir Path directory) throws Exception {
        UUID alice = UUID.randomUUID();
        UUID bob = UUID.randomUUID();
        UUID delivery = UUID.randomUUID();
        UUID charlie = UUID.randomUUID();
        var chef = new JournalIntroduction.Role("chef", "role.veiled.chef.name", "role.veiled.chef.ability",
            Team.GOOD, RoleArchetype.VILLAGER);
        var players = new ArrayList<>(List.of(new JournalIntroduction.Player(alice, "Alice", chef, chef),
            new JournalIntroduction.Player(bob, "Bob", chef, chef),
            new JournalIntroduction.Player(charlie, "Charlie", chef, chef)));
        var link = new LunaticPresentedIdentity(new LunaticEpisode(alice, 0), bob, charlie);
        var assignment = new RecordedFact<>(1, new FactContext(0, MatchPhase.STARTING, 0),
            new LunaticPresentedIdentity.Assigned(link, null));
        var introduction = new JournalIntroduction(new RosterCounts(3, 0, 0, 0), 1, 1, false, false,
            List.of(chef), players, List.of(assignment));
        var targets = new ArrayList<>(List.of(bob));
        var observation = new InformationDelivered(delivery, alice, InformationSubject.player(bob), null,
            InformationValue.text("true"), InformationValue.text("delivered"), true);
        var vote = new VoteOutcomeRecord(1, 2, 5, bob, List.of(alice), List.of(alice, charlie),
            2, 2, null, true, 2, false, List.of(), null);
        var events = new ArrayList<Entry>(List.of(new PhaseStarted(Phase.NIGHT),
            new AbilityChoice(alice, "chef_info", new AbilityTarget.PlayerListTarget(targets)),
            new AbilityResolved(alice, "chef_info", new AbilityTarget.PlayerTarget(bob), false),
            observation, observation, new PhaseStarted(Phase.MORNING), new MorningDeaths(1, List.of()),
            new MorningDeaths(1, List.of()), new PhaseStarted(Phase.MEETING),
            new VoteResolved(vote, new BoardUpdate.Added(new BoardEntry(bob, 2, 2))), new UnresolvedEnd()));
        var journal = new MatchJournal(directory.resolve("match.md"), introduction);
        journal.committed(new CommittedHistoryBatch(events));

        players.clear();
        targets.clear();
        events.clear();
        journal.startOpening();
        journal.ready().get(2, TimeUnit.SECONDS);
        journal.finishAsync().workerFinished().get(2, TimeUnit.SECONDS);
        journal.finishAsync().outputCompletion().join();

        String rendered = Files.readString(journal.path()).replace("\r\n", "\n");
        assertTrue(rendered.startsWith("# Veiled Match Journal\n\n"));
        assertTrue(rendered.contains("Alice is the Chef [Good, Villager].\nBob is the Chef [Good, Villager].\n"));
        assertTrue(rendered.endsWith("""
            Lunatic presentation 1. Alice learns that Charlie is a Lunatic. Bob observes their choices.

            ## Seating

            Clockwise seating order: Alice, Bob and Charlie.

            ## First Night

            Alice chooses Bob for %1$s.
            Alice uses %1$s on Bob, but the ability does not resolve successfully.
            Information subject: Bob.
            Alice is told: delivered.
            The undistorted mechanical result was: true. The delivered information was unreliable.

            ## First Morning

            No player died during the preceding night.

            ## First Meeting

            Alice vote YES.
            Effective YES votes: Alice and Charlie.
            2 YES votes are counted. 2 are required.
            Bob is added to the execution board with 2 placement score.

            ## Match End

            The match ended without a resolved winner.
            """.formatted(EnglishCatalog.abilityName("chef_info"))));
    }

    @Test void retainedInputBudgetIncludesNestedInformationEvenWhenRenderingWouldUseLess() throws Exception {
        UUID player = UUID.randomUUID();
        var information = InformationValue.text("value".repeat(200));
        var delivery = new InformationDelivered(null, player, InformationSubject.none(), null,
            information, InformationValue.text("short"), false);
        var oversized = new JournalWork.Events(CommittedHistoryBatch.single(delivery));
        var sink = new AsyncJournalSink<JournalWork>(ByteArrayOutputStream::new,
            new AsyncJournalSink.Policy(4, 1024, 1024, 10),
            (work, output) -> fail("Rejected input should not be formatted"));

        assertEquals(AsyncJournalSink.AppendResult.FAILED, sink.append(oversized, JournalInputSize.bytes(oversized)));
        sink.finish().workerFinished().get(2, TimeUnit.SECONDS);
        assertEquals(0, sink.status().accepted());
        assertEquals(1, sink.status().failedSequence());
    }
}
