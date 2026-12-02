package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.List;

public record BoardPlacementResolution(boolean ordinaryThresholdMet, boolean thresholdBypassed, int placementScore,
        List<BoardQualificationBlock> blocks, List<BoardPlacementEffect> effects, int requiredForQualification) {
    public BoardPlacementResolution {
        blocks = List.copyOf(blocks);
        effects = List.copyOf(effects);
    }

    public boolean qualifies() {
        return (ordinaryThresholdMet || thresholdBypassed) && blocks.isEmpty();
    }
}
