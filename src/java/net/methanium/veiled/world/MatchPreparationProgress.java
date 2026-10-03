package net.methanium.veiled.world;

public record MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail) {
    public static MatchPreparationProgress stage(MatchPreparationStage stage) {
        return new MatchPreparationProgress(stage, 0, 0, "");
    }
}
