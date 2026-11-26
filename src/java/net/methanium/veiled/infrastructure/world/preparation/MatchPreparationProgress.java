package net.methanium.veiled.infrastructure.world.preparation;

public record MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail, boolean waitingForResources) {
    public MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail) {
        this(stage, completed, total, detail, false);
    }

    public static MatchPreparationProgress stage(MatchPreparationStage stage) {
        return new MatchPreparationProgress(stage, 0, 0, "");
    }
}
