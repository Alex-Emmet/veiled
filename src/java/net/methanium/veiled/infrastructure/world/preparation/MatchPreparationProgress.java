package net.methanium.veiled.infrastructure.world.preparation;

import net.methanium.veiled.infrastructure.world.storage.IoProgress;

public record MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail,
        boolean waitingForResources, IoProgress.Unit unit, IoProgress.State state) {
    public MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail, boolean waitingForResources) {
        this(stage, completed, total, detail, waitingForResources,
            IoProgress.Unit.NONE, waitingForResources ? IoProgress.State.QUEUED : IoProgress.State.RUNNING);
    }

    public static MatchPreparationProgress creation(IoProgress progress) {
        return new MatchPreparationProgress(MatchPreparationStage.CREATING_RUNTIME, progress.completed(), progress.total(),
            progress.operation(), progress.state() == IoProgress.State.QUEUED,
            progress.unit(), progress.state());
    }

    public MatchPreparationProgress(MatchPreparationStage stage, long completed, long total, String detail) {
        this(stage, completed, total, detail, false);
    }

    public static MatchPreparationProgress stage(MatchPreparationStage stage) {
        return new MatchPreparationProgress(stage, 0, 0, "");
    }
}
