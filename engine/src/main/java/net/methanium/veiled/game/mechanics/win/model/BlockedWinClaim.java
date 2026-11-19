package net.methanium.veiled.game.mechanics.win.model;

import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.List;

public record BlockedWinClaim(WinClaim claim, List<WinBlocker> blockers) {
    public BlockedWinClaim { blockers = List.copyOf(blockers); }
}
