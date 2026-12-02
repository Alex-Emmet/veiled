package net.methanium.veiled.client.screen.book.reference;

import net.methanium.veiled.game.content.core.roles.policies.CoreRoleParameters;
import net.methanium.veiled.game.content.core.roles.state.RationalChance;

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
