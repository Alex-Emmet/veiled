package net.methanium.veiled.recap;

import static org.junit.jupiter.api.Assertions.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import net.methanium.veiled.game.meeting.EffectiveVoteState;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.recap.model.*;

class RecapModelTest {
    @Test void copiesNestedMessageLists() {
        var items = new ArrayList<>(List.of(RecapMessage.of("result.veiled.winning.good")));
        var sequence = new RecapMessage.Sequence(items);
        items.clear();
        assertEquals(1, sequence.values().size());
        assertThrows(UnsupportedOperationException.class, () -> sequence.values().clear());
    }

    @Test void rejectsContradictoryBallotEntries() {
        UUID player = UUID.randomUUID();
        assertThrows(IllegalArgumentException.class, () -> new BallotVoterView(player,
            BallotEntryStatus.NOT_REACHED, VoteIntent.YES, EffectiveVoteState.YES, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new BallotVoterView(player,
            BallotEntryStatus.LOCKED, VoteIntent.YES, EffectiveVoteState.PENDING, List.of()));
        assertDoesNotThrow(() -> new BallotVoterView(player, BallotEntryStatus.PENDING_AT_CLOSE,
            VoteIntent.YES, EffectiveVoteState.PENDING, List.of()));
    }

    @Test void validatesBoundsAndManifest() {
        assertThrows(IllegalArgumentException.class, () -> new RecapBounds(2, 1));
        var limits = new RecapLimits(4, 10, 40, 20, 20, 4);
        assertEquals(5, limits.expectedFragmentLength(2, 3, 25));
        assertThrows(IllegalArgumentException.class, () -> limits.validateManifest(2, 25));
    }
}
