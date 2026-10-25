package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

/** Contains only fields identical for every participant. */
public record PublicMatchView(UUID matchId, long revision, long sampledTick, MatchPhase phase, int round, long ticksRemaining,
        List<PlayerPublicView> players, List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
        PublicMatchParametersView publicParameters, TableLayoutView tableLayout, MeetingPublicView meeting,
        ClientTimingView clientTiming, GameResultView result,
        List<net.methanium.veiled.game.presentation.PublicDeclaration> publicDeclarations) {
    public PublicMatchView {
        if (revision < 0) throw new IllegalArgumentException("Negative public revision");
        players = List.copyOf(players);
        publicActions = List.copyOf(publicActions);
        publicDeclarations = List.copyOf(publicDeclarations);
    }
}
