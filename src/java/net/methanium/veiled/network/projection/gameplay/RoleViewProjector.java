package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;

public final class RoleViewProjector {
    private RoleViewProjector() {}

    public static RolePublicView project(RoleDefinition role) {
        return project(role, role.team());
    }

    public static RolePublicView project(RoleDefinition role, net.methanium.veiled.game.content.role.definition.Team team) {
        boolean privateSlot = role.id().equals("goon_burdener");
        return new RolePublicView(
            net.methanium.veiled.game.content.role.definition.RoleFamilies.publicRoleId(role.id()),
            privateSlot ? "role.veiled.goon.name" : role.nameTranslationKey(),
            privateSlot ? "role.veiled.goon.timing" : role.timingTranslationKey(),
            privateSlot ? "role.veiled.goon.ability" : role.abilityTranslationKey(),
            privateSlot ? "role.veiled.goon.after_death" : role.afterDeathTranslationKey(),
            team.name(), net.methanium.veiled.game.content.role.definition.RoleFamilies.publicArchetype(role.id(), role.archetype()).name(), role.scores().complexity(),
            role.scores().stability(), role.scores().mimicry(), role.concepts());
    }
}
