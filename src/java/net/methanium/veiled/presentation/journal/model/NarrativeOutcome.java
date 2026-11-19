package net.methanium.veiled.presentation.journal.model;

import java.util.List;

public record NarrativeOutcome(String winningTeam, String reason, List<NarrativeFinalPlayer> players) {
    public NarrativeOutcome { players = List.copyOf(players); }
}
