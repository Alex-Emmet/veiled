package net.methanium.veiled.presentation.recap;

import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

import java.nio.ByteBuffer;
import java.util.*;
import net.methanium.veiled.game.mechanics.meeting.*;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.network.recap.*;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.presentation.recap.model.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RecapCodecTest {
    private static final UUID PLAYER = UUID.randomUUID();

    private MatchRecap sample() {
        var title = RecapMessage.of("result.veiled.chain.joint_decision", new RecapMessage.Sequence(List.of(
            RecapMessage.of("result.veiled.ending.saint_executed.title"),
            RecapMessage.of("result.veiled.ending.mastermind_execution.title"))));
        var message = RecapMessage.of("result.veiled.history.choice", new RecapMessage.Player(PLAYER),
            new RecapMessage.Sequence(List.of(RecapMessage.of("result.veiled.value.role", new RecapMessage.Role("saint")))),
            new RecapMessage.Nested(RecapMessage.of("ability.veiled.common.kill.name")));
        var ballot = new BallotTooltipView(1, List.of(
            new BallotVoterView(PLAYER, BallotEntryStatus.LOCKED, VoteIntent.YES, EffectiveVoteState.NO,
                List.of(RecapMessage.of("result.veiled.ballot.reason.no_ghost_vote"))),
            new BallotVoterView(UUID.randomUUID(), BallotEntryStatus.NOT_REACHED, null, null, List.of()),
            new BallotVoterView(UUID.randomUUID(), BallotEntryStatus.PENDING_AT_CLOSE, VoteIntent.YES, EffectiveVoteState.PENDING,
                List.of(RecapMessage.of("result.veiled.ballot.reason.master_unlocked", new RecapMessage.Player(PLAYER))))));
        return new MatchRecap(UUID.randomUUID(), 1, new RecapBounds(1, 3), Team.BAD, false,
            List.of(new RecapPlayer(PLAYER, "literal %1$s", 0, "saint", "saint", Team.GOOD, false, PersonalResult.LOSS)),
            new VictoryStory(title, List.of(new RecapSubtitle(message, List.of(1L))), List.of("saint_executed", "mastermind_execution")),
            List.of(new RecapRow(1, new RecapSectionId(0, RecapSectionKind.NIGHT, 1), message,
                List.of(RecapMessage.of("result.veiled.value.number", new RecapMessage.Number(42))), Optional.of(ballot), List.of(1L, 2L))));
    }

    @Test void roundTripPreservesTypedMessagesBallotStatusesAndEvidence() {
        var recap = sample();
        assertEquals(recap, RecapCodec.decode(RecapCodec.encode(recap)));
    }

    @Test void terminalFallbackKeepsPersonalResultsWithoutEncodingTheRoster() {
        var sample = sample();
        var players = new ArrayList<>(sample.players());
        for (int seat = 1; seat <= RecapProtocol.MAX_PLAYERS; seat++) {
            players.add(new RecapPlayer(new UUID(0, seat), "Player " + seat, seat,
                "imp", "imp", Team.BAD, true, PersonalResult.WIN));
        }
        var recap = new MatchRecap(sample.matchId(), sample.revision(), sample.bounds(),
            sample.winningTeam(), sample.aborted(), players, sample.story(), sample.rows());

        var plan = MatchEndPlan.fallback(recap);
        var decoded = RecapCodec.decode(plan.content());
        assertTrue(decoded.players().isEmpty());
        assertEquals(recap.winningTeam(), decoded.winningTeam());
        assertEquals(PersonalResult.LOSS, plan.personalResult(PLAYER));
        assertEquals(PersonalResult.WIN, plan.personalResult(players.getLast().id()));
    }
    @Test void finalPublicHistorySurvivesArchiveEncoding() {
        var target = net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData.player(PLAYER);
        var action = new net.methanium.veiled.network.view.gameplay.publicview.PublicActionView(1, 15L, PLAYER, "generic",
            net.methanium.veiled.network.view.gameplay.publicview.PublicActionKind.PLAYER_ACTION, target);
        var declaration = new net.methanium.veiled.game.knowledge.presentation.PublicDeclaration(1, 1, "title", "subtitle", "argument");
        var death = new net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement(6, 1, List.of(PLAYER, UUID.randomUUID()), "death", "Player");
        var history = new FinalPublicHistory(List.of(action), List.of(declaration), List.of(death));
        var recap = sample().withPublicHistory(history);
        assertEquals(history, RecapCodec.decode(RecapCodec.encode(recap)).publicHistory());
    }

    @Test void rejectsTruncationTrailingDataAndUnsupportedSchema() {
        byte[] encoded = RecapCodec.encode(sample());
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.decode(Arrays.copyOf(encoded, encoded.length - 1)));
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.decode(Arrays.copyOf(encoded, encoded.length + 1)));
        byte[] legacy = encoded.clone();
        ByteBuffer.wrap(legacy).putInt(4, 3);
        assertEquals("Unsupported recap schema", assertThrows(IllegalArgumentException.class, () -> RecapCodec.decode(legacy)).getMessage());
        ByteBuffer.wrap(encoded).putInt(4, 99);
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.decode(encoded));
    }
    @Test void rejectsInvalidCountsBeforeAllocating() {
        byte[] encoded = RecapCodec.encode(sample());
        // Magic, schema, match UUID, revision, two boundaries, team, aborted.
        ByteBuffer.wrap(encoded).putInt(50, Integer.MAX_VALUE);
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.decode(encoded));
    }
    @Test void rejectsExcessiveDepthAndOversizedText() {
        RecapMessage title = RecapMessage.of("result.veiled.ending.saint_executed.title");
        for (int i = 0; i < 20; i++) title = RecapMessage.of("result.veiled.value.list", new RecapMessage.Nested(title));
        var recap = sample();
        var tooDeep = new MatchRecap(recap.matchId(), 1, recap.bounds(), Team.BAD, false, recap.players(),
            new VictoryStory(title, List.of(), List.of()), List.of());
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.encode(tooDeep));
        var tooLong = new MatchRecap(recap.matchId(), 1, recap.bounds(), Team.BAD, false, recap.players(),
            new VictoryStory(RecapMessage.of("result.veiled.value.text", new RecapMessage.Text("x".repeat(20_000))), List.of(), List.of()), List.of());
        assertThrows(IllegalArgumentException.class, () -> RecapCodec.encode(tooLong));
    }
    @Test void fragmentsDefensivelyCopyArraysAndManifestChecksExactCount() {
        var key = new RecapKey(UUID.randomUUID(), UUID.randomUUID());
        byte[] bytes = {1}; var fragment = new RecapFragmentPayload(key, 1, UUID.randomUUID(), "0".repeat(64), 0, bytes);
        bytes[0] = 2; assertEquals(1, fragment.bytes()[0]);
        fragment.bytes()[0] = 3; assertEquals(1, fragment.bytes()[0]);
        assertThrows(IllegalArgumentException.class, () -> new RecapManifestPayload(key, 1, UUID.randomUUID(), "0".repeat(64), 2, 1));
    }
    @Test void roundTripPreservesHistoricalMetadataAndSemanticReferences() {
        var sample = sample();
        var role = new RecapRole("goon", "role.veiled.goon.name", "role.veiled.goon.timing", "role.veiled.goon.ability", "",
            Team.GOOD, net.methanium.veiled.game.content.role.definition.RoleArchetype.BURDENER, "NEUTRAL");
        var recap = new MatchRecap(sample.matchId(), 2, sample.bounds(), sample.winningTeam(), false, sample.players(),
            new VictoryStory(RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(List.of(
                RecapMessage.of("result.veiled.value.team", new RecapMessage.TeamRef(Team.BAD)),
                RecapMessage.of("result.veiled.value.archetype", new RecapMessage.ArchetypeRef(net.methanium.veiled.game.content.role.definition.RoleArchetype.INSTIGATOR)),
                RecapMessage.of("result.veiled.value.term", new RecapMessage.TermRef("execution"))))), List.of(), List.of()),
            sample.rows(), List.of(role), Map.of("chance.mayor_redirect", "1/2"));
        assertEquals(recap, RecapCodec.decode(RecapCodec.encode(recap)));
        assertThrows(IllegalArgumentException.class, () -> new RecapMessage.TermRef("../evil"));
    }
}
