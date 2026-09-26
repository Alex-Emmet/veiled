package net.methanium.veiled.game.role;

public record RoleTextKeys(String name, String timing, String ability, String afterDeath) {
    public static RoleTextKeys veiled(String id) {
        String root = "role.veiled." + id + ".";
        return new RoleTextKeys(root + "name", root + "timing", root + "ability", root + "after_death");
    }

    public static final RoleTextKeys NONE = new RoleTextKeys("", "", "", "");
}
