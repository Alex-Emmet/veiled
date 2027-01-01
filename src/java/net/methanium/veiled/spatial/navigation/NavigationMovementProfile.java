package net.methanium.veiled.spatial.navigation;

/** How a player moves, as far as routes are concerned. A change needs a new movement profile id in MapCompatibility. */
public final class NavigationMovementProfile {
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
    /** The deepest fall a route may use, whether the player steps off a ledge or jumps down. */
    public static final double MAXIMUM_DROP = 8;
    /** The highest ledge a player can climb onto out of shallow water. */
    public static final double WADING_RISE = 1.01;
    /** Wading is about half as fast as walking. */
    public static final double WADING_COST = 2;
    public static final double JUMP_GRAVITY = 32;
    public static final double JUMP_LAUNCH_LIMIT = 8.5;
    public static final double SHORT_JUMP_HORIZONTAL_SPEED = 6;
    public static final double FOOT_SAMPLE_SPACING = .125;
    public static final double SWEEP_SAMPLE_SPACING = .25;

    private NavigationMovementProfile() {}

    public static double jumpAirtime(double horizontal) {
        return Math.max(.35, Math.min(1.1, horizontal / 4.3));
    }

    public static double jumpLaunch(double airtime, double heightDelta) {
        return heightDelta / airtime + JUMP_GRAVITY * airtime / 2;
    }

    /** Deep falls last longer than the horizontal distance alone would suggest. */
    public static double jumpAirtime(double horizontal, double heightDelta) {
        return Math.max(jumpAirtime(horizontal), Math.sqrt(2 * Math.max(0, -heightDelta) / JUMP_GRAVITY));
    }

    public static boolean withinJumpEnvelope(double horizontal, double heightDelta) {
        return horizontal <= JUMP_REACH && heightDelta <= JUMP_RISE && heightDelta >= -MAXIMUM_DROP;
    }

    public static boolean canLaunchJump(double horizontal, double heightDelta) {
        if (!withinJumpEnvelope(horizontal, heightDelta)) return false;
        double launch = jumpLaunch(jumpAirtime(horizontal, heightDelta), heightDelta);
        return launch >= -1e-9 && launch <= JUMP_LAUNCH_LIMIT;
    }
}
