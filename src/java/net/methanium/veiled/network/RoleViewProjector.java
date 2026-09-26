package net.methanium.veiled.network;

import net.methanium.veiled.game.role.RoleDefinition;
import net.methanium.veiled.network.view.RolePublicView;

public final class RoleViewProjector {
    private RoleViewProjector() {}

    public static RolePublicView project(RoleDefinition role) {
        return new RolePublicView(
            role.id(), role.nameTranslationKey(), role.timingTranslationKey(), role.abilityTranslationKey(),
            role.afterDeathTranslationKey(),
            role.team().name(), role.archetype().name(), role.scores().complexity(),
            role.scores().stability(), role.scores().mimicry());
    }
}
