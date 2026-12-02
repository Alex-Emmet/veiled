package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public final class RoleDisplay {
    private RoleDisplay() {}
    public static String archetype(String id, String archetype) { return RoleFamilies.GOON.contains(id) ? "NEUTRAL" : archetype; }
}
