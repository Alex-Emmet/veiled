package net.methanium.veiled.game.history.query;

import net.methanium.veiled.game.history.MatchLedger;
import net.methanium.veiled.game.history.action.AbilityDecisionRecord;
import net.methanium.veiled.game.history.action.NightTargetCommitmentRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.history.role.NightOpeningSeatsRecord;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.event.AbilityTrigger;
import net.methanium.veiled.game.content.role.definition.Team;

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

    public Set<UUID> livingNeighboursAtNightStart(int round, UUID observer) {
        var opening = ledger.factValues(NightOpeningSeatsRecord.class).stream()
            .filter(record -> record.round() == round)
            .findFirst()
            .orElseThrow(() -> new IllegalStateException("Missing opening seat snapshot for round " + round));

        List<UUID> living = opening.livingInSeatOrder();
        int index = living.indexOf(observer);
        if (index < 0 || living.size() <= 1) return Set.of();

        int size = living.size();
        return Set.copyOf(List.of(
            living.get(Math.floorMod(index - 1, size)),
            living.get((index + 1) % size)));
    }

    public boolean wasDirectlyTargetedByBadNightAbility(int round, Set<UUID> possibleVictims) {
        if (possibleVictims.isEmpty()) return false;

        return ledger.factValues(NightTargetCommitmentRecord.class).stream()
            .anyMatch(record -> record.round() == round
                && record.actingTeam() == Team.BAD
                && record.targets().stream().anyMatch(possibleVictims::contains));
    }
}
