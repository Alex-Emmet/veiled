package net.methanium.veiled.network.view;

import java.util.List;

public record GameResultView(String winningTeam, String ruleId, String descriptionTranslationKey,
        List<FinalPlayerView> players) {}
