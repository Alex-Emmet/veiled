package net.methanium.veiled.config.model;

public record MatchEndAudioSettings(int clearCost, int outerCost, double farLowPassAlpha) {
    public MatchEndAudioSettings {
        if (clearCost < 0 || outerCost <= clearCost || outerCost > 256 || !Double.isFinite(farLowPassAlpha)
                || farLowPassAlpha <= 0 || farLowPassAlpha > 1)
            throw new IllegalArgumentException("Invalid match-end audio envelope");
    }
    public static MatchEndAudioSettings defaults() { return new MatchEndAudioSettings(10, 50, 0.3); }
}
