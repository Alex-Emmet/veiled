package net.methanium.veiled.network.view;

import java.util.List;

public record GameResultView(String winningTeam, String ruleId, String descriptionTranslationKey,
        List<FinalPlayerView> players,
        List<net.methanium.veiled.game.presentation.PublicDeathAnnouncement> publicDeathAnnouncements) {
    public GameResultView {
        players = List.copyOf(players);
        publicDeathAnnouncements = List.copyOf(publicDeathAnnouncements);
    }
}
