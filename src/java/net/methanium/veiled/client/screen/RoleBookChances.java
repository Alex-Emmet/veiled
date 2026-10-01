package net.methanium.veiled.client.screen;

import net.methanium.veiled.game.core.CoreRoleParameters;
import net.methanium.veiled.game.core.RationalChance;

final class RoleBookChances {
    private RoleBookChances() {}

    static RationalChance require(String id) {
        return switch (id) {
            case "mayor_redirect" -> CoreRoleParameters.MAYOR_REDIRECT;
            case "shabaloth_revive" -> CoreRoleParameters.SHABALOTH_REVIVE;
            default -> throw new IllegalArgumentException("Unknown public chance: " + id);
        };
    }
}
