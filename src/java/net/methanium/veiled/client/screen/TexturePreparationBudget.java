package net.methanium.veiled.client.screen;

final class TexturePreparationBudget {
    private int remaining;
    TexturePreparationBudget(int maximum) { remaining = maximum; }
    boolean tryAcquire() { if (remaining <= 0) return false; remaining--; return true; }
}
