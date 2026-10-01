package net.methanium.veiled.game.core;

public record RationalChance(int numerator, int denominator) {
    public RationalChance {
        if (denominator <= 0) throw new IllegalArgumentException("denominator must be positive");
        if (numerator < 0 || numerator > denominator) throw new IllegalArgumentException("invalid chance");
    }

    public double asDouble() { return (double) numerator / denominator; }
}
