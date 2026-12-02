package net.methanium.veiled.game.content.core.roles.policies;

import java.util.Set;

public final class BorrowableAbilities {
    // Default deny. These abilities have no setup memory, collective action or identity-dependent rules.
    public static final Set<String> IDS = Set.of("monk_protect", "dreamer_info",
        "chambermaid_info", "apothecary_info", "tracker_info");

    private BorrowableAbilities() {}
}
