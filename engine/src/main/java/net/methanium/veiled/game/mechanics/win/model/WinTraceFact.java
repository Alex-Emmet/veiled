package net.methanium.veiled.game.mechanics.win.model;

import net.methanium.veiled.game.mechanics.win.rules.*;

public record WinTraceFact(Kind kind, WinBlocker blocker, WinClaim claim) implements net.methanium.veiled.game.history.HistoryFact {
    public enum Kind { ACTIVATED, CLAIM_BLOCKED, CLAIM_WITHDRAWN, RELEASED }
}
