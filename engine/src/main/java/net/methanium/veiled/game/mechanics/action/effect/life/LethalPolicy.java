package net.methanium.veiled.game.mechanics.action.effect.life;

public record LethalPolicy(boolean ignoresProtection, boolean ignoresImmunity, boolean replaceable) {
    public static final LethalPolicy NORMAL = new LethalPolicy(false, false, true);
    public static final LethalPolicy UNSTOPPABLE = new LethalPolicy(true, true, false);
}
