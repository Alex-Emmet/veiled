package net.methanium.veiled.game.role;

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
