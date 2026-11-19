package net.methanium.veiled.config.model;

public record MatchEndAudioOverrides(Integer clearCost, Integer outerCost, Double farLowPassAlpha) {
    public MatchEndAudioSettings resolve(MatchEndAudioSettings defaults) {
        return new MatchEndAudioSettings(clearCost == null ? defaults.clearCost() : clearCost,
            outerCost == null ? defaults.outerCost() : outerCost,
            farLowPassAlpha == null ? defaults.farLowPassAlpha() : farLowPassAlpha);
    }
    public static MatchEndAudioOverrides all(MatchEndAudioSettings settings) {
        return new MatchEndAudioOverrides(settings.clearCost(), settings.outerCost(), settings.farLowPassAlpha());
    }
}
