package net.methanium.veiled.game.knowledge.information.domain;

import java.math.BigInteger;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.knowledge.information.value.InformationValueType;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;
import net.methanium.veiled.game.mechanics.resolution.ResolutionWorkBudget;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;

record PlayerListInputs(List<UUID> eligible, int amount, InformationValue truth) implements DomainInputs {
    PlayerListInputs {
        if (eligible.size() < amount) throw new IllegalStateException("Not enough players for information domain");
        eligible = SegmentedList.freeze(eligible);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return DomainSearch.filter(new PlayerCombinations(eligible, amount), ignored -> ExactWork.completed(true),
            players -> InformationDomains.presentPlayers(players, truth));
    }

    ExactWork<InformationCandidateSet> beginCandidateSet() {
        return new ExactWork.Capture<>("Candidate preparation is incomplete") {
            private final int terms = Math.min(amount, eligible.size() - amount);
            private BigInteger count = BigInteger.ONE;
            private int term = 1;
            private final Set<UUID> truthPlayers = new HashSet<>();
            private int truthIndex;
            private int eligibleIndex;
            private int matched;

            @Override
            protected InformationCandidateSet capture(ResolutionWorkBudget budget) {
                if (amount < 0) throw new IllegalArgumentException("Invalid combination size");
                while (term <= terms) {
                    if (!budget.trySpend()) return null;
                    count = count.multiply(BigInteger.valueOf(eligible.size() - terms + term))
                        .divide(BigInteger.valueOf(term));
                    term++;
                }
                if (truth.type() != InformationValueType.PLAYERS) {
                    throw new IllegalStateException("Information domain contains mixed value types");
                }
                while (truthIndex < truth.players().size()) {
                    if (!budget.trySpend()) return null;
                    truthPlayers.add(truth.players().get(truthIndex++));
                }
                while (eligibleIndex < eligible.size() && matched < amount) {
                    if (!budget.trySpend()) return null;
                    if (truthPlayers.contains(eligible.get(eligibleIndex++))) matched++;
                }
                if (!budget.trySpend()) return null;
                if (truthPlayers.size() != amount || matched != amount) {
                    throw new IllegalStateException("Information domain excludes truth");
                }
                return new InformationCandidateSet(new Combinations(eligible, amount, truth, truthPlayers, count));
            }
        };
    }

    record Combinations(List<UUID> eligible, int amount, InformationValue truth,
            Set<UUID> truthPlayers, BigInteger count) implements InformationCandidateSet.Source {
        Combinations {
            eligible = SegmentedList.freeze(eligible);
            truthPlayers = java.util.Collections.unmodifiableSet(truthPlayers);
        }

        ExactWork<Boolean> beginContains(InformationValue value) {
            if (value.type() != InformationValueType.PLAYERS || value.players().size() != amount) {
                return ExactWork.completed(false);
            }
            return new ExactWork.Capture<>("Candidate lookup is incomplete") {
                private int index;
                private int matched;
                private boolean presentInOrder = true;
                private boolean matchesTruthSet = true;
                private boolean matchesTruthValue = truth.players().size() == amount;

                @Override
                protected Boolean capture(ResolutionWorkBudget budget) {
                    while (matched < amount) {
                        if (!budget.trySpend()) return null;
                        var next = value.players().get(matched);
                        if (presentInOrder && index < eligible.size()) {
                            if (!eligible.get(index++).equals(next)) continue;
                        } else {
                            presentInOrder = false;
                        }
                        matchesTruthSet &= truthPlayers.contains(next);
                        matchesTruthValue &= matched < truth.players().size() && truth.players().get(matched).equals(next);
                        matched++;
                    }
                    return matchesTruthValue || presentInOrder && !matchesTruthSet;
                }
            };
        }

        @Override
        public ExactWork<InformationValue> beginRead(BigInteger ordinal) {
            return new ExactWork.Capture<>("Candidate read is incomplete") {
                private final SegmentedList.Builder<UUID> chosen = new SegmentedList.Builder<>();
                private int remaining = amount;
                private int index;
                private BigInteger population = count;
                private BigInteger rank = ordinal;
                private boolean matchesTruth = true;

                @Override
                protected InformationValue capture(ResolutionWorkBudget budget) {
                    while (remaining > 0) {
                        if (!budget.trySpend()) return null;
                        int available = eligible.size() - index;
                        var including = population.multiply(BigInteger.valueOf(remaining))
                            .divide(BigInteger.valueOf(available));
                        var player = eligible.get(index++);
                        if (rank.compareTo(including) < 0) {
                            chosen.add(player);
                            matchesTruth &= truthPlayers.contains(player);
                            population = including;
                            remaining--;
                        } else {
                            population = population.subtract(including);
                            rank = rank.subtract(including);
                        }
                    }
                    return matchesTruth ? truth : InformationValue.players(chosen.seal());
                }
            };
        }
    }
}
