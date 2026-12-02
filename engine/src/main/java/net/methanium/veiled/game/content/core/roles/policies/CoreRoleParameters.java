package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.content.core.roles.state.RationalChance;

public final class CoreRoleParameters {
    private CoreRoleParameters() {}

    public static final int INSTIGATOR_SAFE_CLAIM_COUNT = 2;
    public static final int SNITCH_SAFE_CLAIM_COUNT = 3;
    public static final RationalChance SHABALOTH_REVIVE = new RationalChance(1, 2);
    public static final RationalChance MAYOR_REDIRECT = new RationalChance(1, 2);

    public static void validate() {
        if (INSTIGATOR_SAFE_CLAIM_COUNT < 0) {
            throw new IllegalStateException("Instigator safe-claim count must be non-negative");
        }
        if (SNITCH_SAFE_CLAIM_COUNT < 0) {
            throw new IllegalStateException("Snitch safe-claim count must be non-negative");
        }
    }
}
