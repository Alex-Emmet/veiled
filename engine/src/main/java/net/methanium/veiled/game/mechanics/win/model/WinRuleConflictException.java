package net.methanium.veiled.game.mechanics.win.model;

import java.util.List;

public final class WinRuleConflictException extends IllegalStateException {
    private final List<WinClaim> claims;

    public WinRuleConflictException(List<WinClaim> claims) {
        super("Conflicting Veiled win rules: " + claims);
        this.claims = List.copyOf(claims);
    }

    public List<WinClaim> claims() { return claims; }
}
