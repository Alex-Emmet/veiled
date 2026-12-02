package net.methanium.veiled.server.match;

import net.methanium.veiled.server.*;

import net.methanium.veiled.config.model.LocatorBarMode;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.gamerules.GameRules;

/** 26.3 shares gamerules across levels. Own the temporary change until runtime cleanup completes. */
public final class MatchLocatorPolicy {
    private ServerLevel level;
    private boolean previous;

    public void prepare(ServerLevel matchLevel, LocatorBarMode mode) {
        if (level != null) throw new IllegalStateException("A match already owns the locator gamerule");
        previous = matchLevel.getGameRules().get(GameRules.LOCATOR_BAR);
        level = matchLevel;
        matchLevel.getGameRules().set(GameRules.LOCATOR_BAR, mode.enabled(), matchLevel.getServer());
        // Explicitly remove any pre-existing connections before participants enter an Off match.
        if (!mode.enabled()) matchLevel.getWaypointManager().breakAllConnections();
    }

    public void restore(ServerLevel matchLevel) {
        if (level != matchLevel) return;
        restore();
    }

    public void restore() {
        if (level == null) return;
        level.getGameRules().set(GameRules.LOCATOR_BAR, previous, level.getServer());
        level = null;
    }
}
