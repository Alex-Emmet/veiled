package net.methanium.veiled.spatial.navigation.page;

import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;

public enum NavigationMovementProfile {
    V5(MapCompatibility.LEGACY_MOVEMENT_PROFILE),
    V6(MapCompatibility.SPARSE_JUMP_MOVEMENT_PROFILE);

    public static final double BODY_WIDTH = .6;
    public static final double BODY_HEIGHT = 1.8;
    public static final double SAMPLE_SPACING = .5;
    public static final int WALK_COLUMNS = 3;
    public static final double WALK_REACH = SAMPLE_SPACING * WALK_COLUMNS;
    public static final double WALK_LANDING_WINDOW = .6;
    public static final double WALK_HEIGHT_LIMIT = 1.01;
    public static final double CLIMB_HEIGHT_LIMIT = 1.01;
    public static final double CLIMB_REACH = 1.5;
    public static final double JUMP_REACH = 4.5;
    public static final double JUMP_RISE = 1.25;
    public static final double JUMP_DROP = 3;
    public static final double JUMP_GRAVITY = 32;
    public static final double JUMP_LAUNCH_LIMIT = 8.5;
    public static final double SHORT_JUMP_HORIZONTAL_SPEED = 6;
    public static final double STEP_OFF_DROP = 1;
    public static final double FOOT_SAMPLE_SPACING = .125;
    public static final double SWEEP_SAMPLE_SPACING = .25;

    private final String id;

    NavigationMovementProfile(String id) { this.id = id; }

    public String id() { return id; }

    public static boolean supported(String id) { return V5.id.equals(id) || V6.id.equals(id); }

    public static double jumpAirtime(double horizontal) {
        return Math.max(.35, Math.min(1.1, horizontal / 4.3));
    }

    public static double jumpLaunch(double airtime, double heightDelta) {
        return heightDelta / airtime + JUMP_GRAVITY * airtime / 2;
    }

    public static boolean withinJumpEnvelope(double horizontal, double heightDelta) {
        return horizontal <= JUMP_REACH && heightDelta <= JUMP_RISE && heightDelta >= -JUMP_DROP;
    }

    public static boolean canLaunchJump(double horizontal, double heightDelta) {
        if (!withinJumpEnvelope(horizontal, heightDelta)) return false;
        double launch = jumpLaunch(jumpAirtime(horizontal), heightDelta);
        return launch >= 0 && launch <= JUMP_LAUNCH_LIMIT;
    }
}
