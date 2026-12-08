package net.methanium.veiled.game.mechanics.meeting;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.session.state.GameSession;

public final class MeetingVoteEffects {
    private final GameSession session;

    public MeetingVoteEffects(GameSession session) { this.session = session; }

    public List<FirstYesVoteRule> forVoter(UUID voter) {
        return forVoter(voter, ignored -> {});
    }

    List<FirstYesVoteRule> forVoter(UUID voter, Consumer<FirstYesVoteRule> visitCandidate) {
        return session.ledger().meetingRulesForVoter(session.round(), voter).stream()
            .peek(visitCandidate)
            .sorted(Comparator.comparingInt(FirstYesVoteRule::priority)
                .thenComparingInt(rule -> session.player(rule.source()).seatIndex()).thenComparing(FirstYesVoteRule::id))
            .toList();
    }

    public boolean consumed(FirstYesVoteRule rule) {
        return session.ledger().meetingRuleConsumed(rule.meetingRound(), rule.id());
    }

}
