package net.methanium.veiled.network.projection.gameplay;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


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
