package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTrigger;

/** Historical queries use locked facts, never a player's current role or redirected effects. */
public final class MatchHistoryQueries {
    private final MatchLedger ledger;

    public MatchHistoryQueries(MatchLedger ledger) {
        this.ledger = ledger;
    }

    public List<VoteRecord> votesBy(int round, UUID voter) {
        return ledger.votesInRound(round).stream().filter(vote -> vote.voter().equals(voter)).toList();
    }

    public boolean wasNominated(int round, UUID target) {
        return ledger.nominationsInRound(round).stream().anyMatch(record -> record.nominee().equals(target));
    }

    public List<UUID> selectedNightPlayers(int round, UUID actor) {
        return ledger.abilityDecisionsInRound(round).stream()
            .filter(record -> record.actor().equals(actor))
            .filter(record -> record.kind() == AbilityDecisionRecord.DecisionKind.SELECTED)
            .filter(record -> record.trigger() == AbilityTrigger.ACTIVE_NIGHT)
            .flatMap(record -> record.target().explicitPlayers().stream()).distinct().toList();
    }
}
