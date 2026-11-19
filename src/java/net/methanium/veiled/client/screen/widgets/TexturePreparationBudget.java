package net.methanium.veiled.client.screen.widgets;

public final class TexturePreparationBudget {
    private int remaining;
    public TexturePreparationBudget(int maximum) { remaining = maximum; }
    public boolean tryAcquire() { if (remaining <= 0) return false; remaining--; return true; }
}
