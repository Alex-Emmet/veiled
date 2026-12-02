package net.methanium.veiled.game.mechanics.win.model;

public enum WinPriority {
    STANDARD(100),
    ROLE_OVERRIDE(200),
    HIGHEST_PRECEDENCE(300);

    private final int value;

    WinPriority(int value) { this.value = value; }
    public int value() { return value; }
}
