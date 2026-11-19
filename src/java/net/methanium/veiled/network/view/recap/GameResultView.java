package net.methanium.veiled.network.view.recap;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.List;

public record GameResultView(String winningTeam, String ruleId, String descriptionTranslationKey,
        List<FinalPlayerView> players,
        List<net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement> publicDeathAnnouncements,
        List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations) {
    public GameResultView {
        players = List.copyOf(players);
        publicDeathAnnouncements = List.copyOf(publicDeathAnnouncements);
        publicDeclarations = List.copyOf(publicDeclarations);
    }
}
