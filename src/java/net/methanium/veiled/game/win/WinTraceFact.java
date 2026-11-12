package net.methanium.veiled.game.win;

public record WinTraceFact(Kind kind, WinBlocker blocker, WinClaim claim) {
    public enum Kind { ACTIVATED, CLAIM_BLOCKED, CLAIM_WITHDRAWN, RELEASED }
}
