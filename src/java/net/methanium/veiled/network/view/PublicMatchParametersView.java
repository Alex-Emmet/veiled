package net.methanium.veiled.network.view;

import java.util.List;

public record PublicMatchParametersView(int generalDeadlineDay, int hitmanTargetListLength,
        boolean hitmanPublicTargetList, List<String> publicHitmanTargetRoleIds,
        int hunterTrophyThreshold, int devourerWinThreshold, int plagueInfectionInterval,
        boolean plagueSpreadBothDirections, int martyrStartDay, int demagogueExecutionThreshold,
        boolean provocateurCopiesNightInformation) {
    public PublicMatchParametersView {
        publicHitmanTargetRoleIds = List.copyOf(publicHitmanTargetRoleIds);
    }
    public PublicMatchParametersView(int generalDeadlineDay) {
        this(generalDeadlineDay, 0, false, List.of(), 0, 0, 0, false, 0, 0, true);
    }
}
