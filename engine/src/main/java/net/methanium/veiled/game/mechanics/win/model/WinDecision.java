package net.methanium.veiled.game.mechanics.win.model;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import net.methanium.veiled.game.session.state.GameOutcome;

public record WinDecision(GameOutcome outcome, WinClaim compatibilityPrimary,
        List<WinClaim> decisiveClaims, List<WinClaim> lowerPriorityClaims,
        List<BlockedWinClaim> blockedClaims) {
    public WinDecision {
        decisiveClaims = List.copyOf(decisiveClaims);
        lowerPriorityClaims = List.copyOf(lowerPriorityClaims);
        blockedClaims = List.copyOf(blockedClaims);
    }

    public WinClaim presentationPrimary() {
        return decisiveClaims.stream().min(java.util.Comparator.comparing(WinClaim::ruleId)
            .thenComparing(claim -> claim.owner() == null ? "" : claim.owner().toString())
            .thenComparing(claim -> claim.ownerRoleId() == null ? "" : claim.ownerRoleId())).orElseThrow();
    }
}
