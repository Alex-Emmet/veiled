package net.methanium.veiled.game.ability;

public enum AbilitySuppressionKind {
    ACTIVE_NIGHT;

    public boolean matches(AbilityInstance ability) {
        return ability.definition().actionWindow() == ActionWindow.NIGHT
            && ability.definition().trigger() == AbilityTrigger.ACTIVE_NIGHT;
    }
}
