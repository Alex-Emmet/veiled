package net.methanium.veiled.game.role;

public final class RoleDisplay {
    private RoleDisplay() {}
    public static String archetype(String id, String archetype) { return RoleFamilies.GOON.contains(id) ? "NEUTRAL" : archetype; }
}
