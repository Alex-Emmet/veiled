package net.methanium.veiled.game;

import net.methanium.veiled.config.GameConfig;
import net.methanium.veiled.game.role.RosterConfiguration;
import net.methanium.veiled.game.core.GeneralRules;

public record MatchParameters(int generalDeadlineDay, int hitmanTargetListLength,
        boolean hitmanPublicTargetList, boolean hitmanShowProgress, int hunterTrophyThreshold,
        int devourerWinThreshold, int plagueInfectionInterval, boolean plagueSpreadBothDirections,
        int martyrStartDay, int demagogueExecutionThreshold, boolean provocateurCopiesNightInformation) {
    public MatchParameters(int generalDeadlineDay) {
        this(generalDeadlineDay, 0, false, true, 0, 0, 0, false, 0, 0, true);
    }
    public MatchParameters {
        if (generalDeadlineDay <= 0) {
            throw new IllegalArgumentException("General deadline day must be positive");
        }
    }

    public static MatchParameters snapshot(GameConfig config, RosterConfiguration roster) {
        var base = roster.publicCounts();
        int deadline = GeneralRules.deadline(config, roster);
        int hitmanLength = config.hitmanTargetListLength() > 0 ? config.hitmanTargetListLength() : base.villagers() - 1;
        int hunterThreshold = config.hunterTrophyThreshold() > 0 ? config.hunterTrophyThreshold() : base.villagers();
        int devourerThreshold = config.devourerWinThreshold() > 0 ? config.devourerWinThreshold() : base.villagers();
        int martyrDay = config.martyrStartDay() > 0 ? config.martyrStartDay() : base.villagers() + base.burdeners();
        int demagogueThreshold = config.demagogueExecutionThreshold() > 0
            ? config.demagogueExecutionThreshold() : base.villagers() + 1;
        if (roster.possibleRoleIds().contains("hitman") && hitmanLength < 1)
            throw new IllegalArgumentException("Hitman contract length must resolve to at least one");
        if (roster.possibleRoleIds().contains("hunter") && hunterThreshold < 1)
            throw new IllegalArgumentException("Hunter Trophy threshold must be positive");
        if (roster.possibleRoleIds().contains("devourer") && devourerThreshold < 1)
            throw new IllegalArgumentException("Devourer threshold must be positive");
        if (roster.possibleRoleIds().contains("martyr") && martyrDay < 1)
            throw new IllegalArgumentException("Martyr start day must be positive");
        if (roster.possibleRoleIds().contains("demagogue") && demagogueThreshold < 1)
            throw new IllegalArgumentException("Demagogue threshold must be positive");
        return new MatchParameters(Math.max(1, deadline), hitmanLength, config.hitmanPublicTargetList(),
            config.hitmanShowProgress(), hunterThreshold, devourerThreshold, config.plagueInfectionInterval(),
            config.plagueSpreadBothDirections(), martyrDay, demagogueThreshold,
            config.provocateurCopiesNightInformation());
    }
}
