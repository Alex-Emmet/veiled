package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.mechanics.meeting.voting.state.CountedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.voting.state.LockedVote;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteChangeCause;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluation;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteEvaluationContext;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteStateChange;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.core.CoreStatuses;

public final class VoteResolver {
    public VoteProgress resolveProgress(GameSession session, VoteSession vote) {
        return evaluate(session, vote).progress();
    }

    public VoteEvaluation evaluate(GameSession session, VoteSession vote) {
        Map<UUID, LockedVote> locked = vote.lockedVotes();
        VoteEvaluationContext context = new VoteEvaluationContext(session, vote.nominee(), locked);
        Map<UUID, EffectiveVoteState> effective = new LinkedHashMap<>();
        var counted = new ArrayList<CountedVote>();
        for (LockedVote lockedVote : locked.values().stream().sorted(Comparator.comparingLong(LockedVote::sequence)).toList()) {
            EffectiveVoteState state = lockedVote.baseYes()
                ? EffectiveVoteState.YES : EffectiveVoteState.NO;
            var changes = new ArrayList<VoteStateChange>();
            var consumptions = new ArrayList<FirstYesVoteRule>();
            for (VoteModifierSnapshot modifier : lockedVote.modifierSnapshots()) {
                if (modifier instanceof FirstYesVoteRule) continue;
                EffectiveVoteState next = modifier.modify(state, context);
                if (next != state) changes.add(new VoteStateChange(state, next, modifier.explainChange(state, next, context)));
                state = next;
            }
            var devoured = session.statuses().find(session.player(lockedVote.voter()), CoreStatuses.DEVOURED);
            if (devoured.isPresent() && state != EffectiveVoteState.NO) {
                var source = devoured.orElseThrow().source();
                changes.add(new VoteStateChange(state, EffectiveVoteState.NO,
                    new VoteChangeCause("devoured", source.actor(), null, source.abilityId())));
                state = EffectiveVoteState.NO;
            }
            if (state == EffectiveVoteState.YES) {
                for (FirstYesVoteRule rule : firstYesRules(lockedVote)) {
                    if (session.voteEffects().consumed(rule)) continue;
                    changes.add(new VoteStateChange(state, EffectiveVoteState.NO,
                        new VoteChangeCause("first_yes_cancelled", rule.source(), null, rule.abilityId())));
                    state = EffectiveVoteState.NO;
                    consumptions.add(rule);
                    break;
                }
            }
            effective.put(lockedVote.voter(), state);
            counted.add(new CountedVote(lockedVote.voter(), lockedVote.intent(), state, lockedVote.baseCause(), changes, consumptions));
        }
        int yesCount = (int) effective.values().stream()
            .filter(value -> value == EffectiveVoteState.YES).count();
        int livingCount = VoteThresholds.livingPlayers(session);
        int requiredCount = VoteThresholds.requiredYes(livingCount);
        return new VoteEvaluation(new VoteProgress(effective, yesCount, livingCount, requiredCount, yesCount >= requiredCount), counted);
    }

    public java.util.List<FirstYesVoteRule> consumedBy(GameSession session, VoteSession vote, LockedVote locked) {
        return evaluate(session, vote).votes().stream().filter(row -> row.voter().equals(locked.voter()))
            .findFirst().map(CountedVote::pendingConsumptions).orElse(java.util.List.of());
    }

    private java.util.List<FirstYesVoteRule> firstYesRules(LockedVote vote) {
        return vote.modifierSnapshots().stream().filter(FirstYesVoteRule.class::isInstance)
            .map(FirstYesVoteRule.class::cast).sorted(java.util.Comparator.comparingInt(FirstYesVoteRule::priority)
                .thenComparing(FirstYesVoteRule::id)).toList();
    }
}
