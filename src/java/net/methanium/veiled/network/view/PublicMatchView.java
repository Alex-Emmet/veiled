package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.MatchPhase;

/** Contains only fields identical for every participant. */
public record PublicMatchView(UUID matchId, long revision, long sampledTick, MatchPhase phase, int round, long ticksRemaining,
        List<PlayerPublicView> players, List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
        PublicMatchParametersView publicParameters, TableLayoutView tableLayout, MeetingPublicView meeting,
        ClientTimingView clientTiming, GameResultView result,
        List<net.methanium.veiled.game.presentation.PublicDeclaration> publicDeclarations, boolean paused) {
    public PublicMatchView {
        if (revision < 0) throw new IllegalArgumentException("Negative public revision");
        players = List.copyOf(players);
        publicActions = List.copyOf(publicActions);
        publicDeclarations = List.copyOf(publicDeclarations);
    }

    public boolean sameContent(PublicMatchView other) {
        return other != null && matchId.equals(other.matchId) && phase == other.phase && round == other.round && paused == other.paused
            && players.equals(other.players) && publicActions.equals(other.publicActions)
            && publicRoster.equals(other.publicRoster) && publicParameters.equals(other.publicParameters)
            && tableLayout.equals(other.tableLayout) && clientTiming.equals(other.clientTiming)
            && java.util.Objects.equals(result, other.result) && publicDeclarations.equals(other.publicDeclarations)
            && meeting.state() == other.meeting.state()
            && java.util.Objects.equals(meeting.currentNominee(), other.meeting.currentNominee())
            && meeting.boardOccupants().equals(other.meeting.boardOccupants())
            && meeting.nominationEndTick() == other.meeting.nominationEndTick();
    }

    public PublicMatchView withRevision(long nextRevision) {
        return new PublicMatchView(matchId, nextRevision, sampledTick, phase, round, ticksRemaining, players,
            publicActions, publicRoster, publicParameters, tableLayout, meeting, clientTiming, result, publicDeclarations, paused);
    }
}
