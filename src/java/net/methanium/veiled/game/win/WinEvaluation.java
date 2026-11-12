package net.methanium.veiled.game.win;

import java.util.List;
import java.util.Optional;

public record WinEvaluation(List<WinClaim> candidates, List<WinBlocker> blockers,
        List<BlockedWinClaim> blockedClaims, Optional<WinDecision> decision) {
    public WinEvaluation {
        candidates = List.copyOf(candidates);
        blockers = List.copyOf(blockers);
        blockedClaims = List.copyOf(blockedClaims);
    }
}
