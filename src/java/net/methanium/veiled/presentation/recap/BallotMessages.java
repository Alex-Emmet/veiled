package net.methanium.veiled.presentation.recap;

import java.util.Locale;
import net.methanium.veiled.presentation.recap.model.*;

/** Recorded vote semantics shared by screen and journal. Never re-evaluates vote rules. */
public final class BallotMessages {
    private BallotMessages() {}
    public static RecapMessage voter(BallotVoterView voter) {
        var player = new RecapMessage.Player(voter.player());
        if (voter.status() == BallotEntryStatus.INELIGIBLE) return RecapMessage.of("result.veiled.ballot.vote.ineligible", player);
        if (voter.status() == BallotEntryStatus.NOT_REACHED) return RecapMessage.of("result.veiled.ballot.vote.not_reached", player);
        var shown = new RecapMessage.Nested(RecapMessage.of("result.veiled.vote." + voter.shown().name().toLowerCase(Locale.ROOT)));
        if (voter.status() == BallotEntryStatus.PENDING_AT_CLOSE) return RecapMessage.of("result.veiled.ballot.vote.pending", player, shown);
        if (voter.shown().name().equals(voter.counted().name())) return RecapMessage.of("result.veiled.ballot.vote", player, shown);
        var counted = new RecapMessage.Nested(RecapMessage.of("result.veiled.vote." + voter.counted().name().toLowerCase(Locale.ROOT)));
        if (voter.reasons().isEmpty()) return RecapMessage.of("result.veiled.ballot.vote.modified_unexplained", player, shown, counted);
        return RecapMessage.of("result.veiled.ballot.vote.modified", player, shown, counted,
            new RecapMessage.Nested(RecapMessage.of("result.veiled.value.list", new RecapMessage.Sequence(voter.reasons()))));
    }
}
