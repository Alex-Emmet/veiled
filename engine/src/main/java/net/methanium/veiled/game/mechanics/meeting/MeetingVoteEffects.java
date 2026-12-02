package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;

import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;

public final class MeetingVoteEffects {
    private final GameSession session;

    public MeetingVoteEffects(GameSession session) { this.session = session; }

    public List<FirstYesVoteRule> forVoter(UUID voter) {
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(FirstYesVoteRule.class::isInstance).map(FirstYesVoteRule.class::cast)
            .filter(rule -> rule.meetingRound() == session.round())
            .filter(rule -> rule.affectedVoter().equals(voter))
            .sorted(Comparator.comparingInt(FirstYesVoteRule::priority)
                .thenComparingInt(rule -> session.player(rule.source()).seatIndex()).thenComparing(FirstYesVoteRule::id))
            .toList();
    }

    public boolean consumed(FirstYesVoteRule rule) {
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(FirstYesConsumption.class::isInstance).map(FirstYesConsumption.class::cast)
            .anyMatch(fact -> fact.round() == rule.meetingRound() && fact.rule().id().equals(rule.id()));
    }

}
