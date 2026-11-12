package net.methanium.veiled.game.win;

import java.util.List;

public record BlockedWinClaim(WinClaim claim, List<WinBlocker> blockers) {
    public BlockedWinClaim { blockers = List.copyOf(blockers); }
}
