package net.methanium.veiled.server.match;

import net.methanium.veiled.server.*;

public enum MatchShutdownStage {
    TERMINAL_PREPARATION,
    SESSION_RELEASE,
    OBSERVER_EVACUATION,
    PORTAL_RELEASE,
    LOCATOR_RESTORE,
    WORLD_RELEASE,
    LOBBY_PUBLICATION,
    COMPLETE
}
