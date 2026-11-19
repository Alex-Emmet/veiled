package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public final class RoleSamplingIdentity {
    private RoleSamplingIdentity() {}

    public static String of(String roleId) {
        if (RoleFamilies.GOON.contains(roleId)) return "goon";
        if (RoleFamilies.POTENTIAL_MAN.contains(roleId)) return "potential_man";
        return roleId;
    }
}
