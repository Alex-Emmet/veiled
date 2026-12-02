package net.methanium.veiled.game.content.role.definition;

import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;


public record RoleTextKeys(String name, String timing, String ability, String afterDeath) {
    public static RoleTextKeys veiled(String id, String timing) {
        String root = "role.veiled." + id + ".";
        return new RoleTextKeys(root + "name", timing, root + "ability", root + "after_death");
    }

    public static RoleTextKeys veiled(String id, String timing, String afterDeath) {
        String root = "role.veiled." + id + ".";
        return new RoleTextKeys(root + "name", timing, root + "ability", afterDeath);
    }

    public static final RoleTextKeys NONE = new RoleTextKeys("", "", "", "");
}
