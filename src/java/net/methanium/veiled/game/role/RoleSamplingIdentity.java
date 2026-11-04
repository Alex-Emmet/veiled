package net.methanium.veiled.game.role;

public final class RoleSamplingIdentity {
    private RoleSamplingIdentity() {}

    public static String of(String roleId) {
        if (RoleFamilies.GOON.contains(roleId)) return "goon";
        if (RoleFamilies.POTENTIAL_MAN.contains(roleId)) return "potential_man";
        return roleId;
    }
}
