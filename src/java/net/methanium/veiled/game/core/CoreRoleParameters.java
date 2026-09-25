package net.methanium.veiled.game.core;

public final class CoreRoleParameters {
    private CoreRoleParameters() {}

    public static final int INSTIGATOR_SAFE_CLAIM_COUNT = 2;
    public static final double SHABALOTH_REVIVE_CHANCE = 0.5;
    public static final double MAYOR_REDIRECT_CHANCE = 0.5;

    public static void validate() {
        if (INSTIGATOR_SAFE_CLAIM_COUNT < 0) {
            throw new IllegalStateException("Instigator safe-claim count must be non-negative");
        }
        probability("Shabaloth revive chance", SHABALOTH_REVIVE_CHANCE);
        probability("Mayor redirect chance", MAYOR_REDIRECT_CHANCE);
    }

    private static void probability(String name, double value) {
        if (!Double.isFinite(value) || value < 0 || value > 1) {
            throw new IllegalStateException(name + " must be between 0 and 1");
        }
    }
}
