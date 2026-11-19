package net.methanium.veiled.game.history.meeting;

import net.methanium.veiled.game.knowledge.information.value.*;

import java.util.List;
import java.util.Locale;

import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;

public enum VoteAuditResult {
    NO_VOTES, DIFFERED, MATCHED;

    public static VoteAuditResult audit(List<VoteRecord> votes) {
        if (votes.isEmpty()) return NO_VOTES;
        return votes.stream().anyMatch(vote ->
            (vote.lockedIntent() == VoteIntent.YES) != vote.effectiveYes()) ? DIFFERED : MATCHED;
    }

    public InformationValue value() {
        return InformationValue.text(name().toLowerCase(Locale.ROOT));
    }
}
