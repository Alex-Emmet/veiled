package net.methanium.veiled.journal;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.information.Observation;

public sealed interface NarrativeFact permits NarrativeFact.Information, NarrativeFact.Vote {
    long sequence();

    record Information(long sequence, int round, Observation observation) implements NarrativeFact {}

    record Vote(long sequence, int round, UUID nominee, int yesVotes, int requiredVotes,
            int qualificationScore, List<UUID> effectiveYes, boolean qualified) implements NarrativeFact {
        public Vote {
            effectiveYes = List.copyOf(effectiveYes);
        }
    }
}
