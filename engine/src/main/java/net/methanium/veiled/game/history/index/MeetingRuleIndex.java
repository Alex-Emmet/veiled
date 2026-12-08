package net.methanium.veiled.game.history.index;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import net.methanium.veiled.game.history.HistoryFact;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesConsumption;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;

public final class MeetingRuleIndex {
    private static final class RoundRules {
        private final Map<UUID, List<FirstYesVoteRule>> byVoter = new HashMap<>();
        private final Set<String> consumed = new HashSet<>();
    }

    private final TreeMap<Integer, RoundRules> rounds = new TreeMap<>();
    private int activeRound;

    public void append(HistoryFact fact) {
        switch (fact) {
            case FirstYesVoteRule rule when rule.meetingRound() >= activeRound ->
                rounds.computeIfAbsent(rule.meetingRound(), ignored -> new RoundRules()).byVoter
                    .computeIfAbsent(rule.affectedVoter(), ignored -> new ArrayList<>()).add(rule);
            case FirstYesConsumption consumption when consumption.round() >= activeRound ->
                rounds.computeIfAbsent(consumption.round(), ignored -> new RoundRules()).consumed.add(consumption.rule().id());
            default -> {}
        }
    }

    public List<FirstYesVoteRule> rulesForVoter(int round, UUID voter) {
        var rules = rounds.get(round);
        return rules == null ? List.of() : List.copyOf(rules.byVoter.getOrDefault(voter, List.of()));
    }

    public boolean consumed(int round, String ruleId) {
        var rules = rounds.get(round);
        return rules != null && rules.consumed.contains(ruleId);
    }

    public void advanceRound(int round) {
        if (round <= activeRound) return;
        activeRound = round;
        rounds.headMap(round, false).clear();
    }
}
