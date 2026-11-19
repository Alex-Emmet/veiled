package net.methanium.veiled.presentation.recap.model;

import java.util.List;

public record BallotTooltipView(long nominationId, List<BallotVoterView> voters) {
    public BallotTooltipView { voters = List.copyOf(voters); }
}
