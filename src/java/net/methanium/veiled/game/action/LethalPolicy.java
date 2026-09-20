package net.methanium.veiled.game.action;

public record LethalPolicy(boolean ignoresProtection, boolean ignoresImmunity, boolean replaceable) {
    public static final LethalPolicy NORMAL = new LethalPolicy(false, false, true);
    public static final LethalPolicy UNSTOPPABLE = new LethalPolicy(true, true, false);
}
