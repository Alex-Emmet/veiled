package net.methanium.veiled.network.view.gameplay.publicview;

import net.methanium.veiled.game.session.state.*;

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
import net.methanium.veiled.network.history.HistoryRows;
import java.util.UUID;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.history.HistoryHead;
import net.methanium.veiled.game.history.action.PublicActionMarker;
import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress;

/** Contains only fields identical for every participant. */
public record PublicMatchView(UUID matchId, long revision, long sampledTick, MatchPhase phase, int round, long ticksRemaining,
        List<PlayerPublicView> players, List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
        PublicMatchParametersView publicParameters, TableLayoutView tableLayout, MeetingPublicView meeting,
        ClientTimingView clientTiming, GameResultView result,
        List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations, boolean paused,
        HistoryHead actionsHead, HistoryHead declarationsHead, List<PublicActionMarker> publicActionMarkers, PublicResolutionProgress progress) {
    public PublicMatchView {
        if (revision < 0) throw new IllegalArgumentException("Negative public revision");
        players = List.copyOf(players);
        publicActions = HistoryRows.freeze(publicActions);
        publicDeclarations = HistoryRows.freeze(publicDeclarations);
        publicActionMarkers = List.copyOf(publicActionMarkers);
        java.util.Objects.requireNonNull(progress);
    }

    public PublicMatchView(UUID matchId, long revision, long sampledTick, MatchPhase phase, int round, long ticksRemaining,
            List<PlayerPublicView> players, List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
            PublicMatchParametersView publicParameters, TableLayoutView tableLayout, MeetingPublicView meeting,
            ClientTimingView clientTiming, GameResultView result,
            List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations, boolean paused) {
        this(matchId, revision, sampledTick, phase, round, ticksRemaining, players, publicActions, publicRoster,
            publicParameters, tableLayout, meeting, clientTiming, result, publicDeclarations, paused, null, null, PublicActionView.currentMarkers(publicActions, round), PublicResolutionProgress.READY);
    }

    public PublicMatchView withHistoryHeads(HistoryHead actions, HistoryHead declarations) {
        return new PublicMatchView(matchId, revision, sampledTick, phase, round, ticksRemaining, players,
            publicActions, publicRoster, publicParameters, tableLayout, meeting, clientTiming, result, publicDeclarations, paused,
            actions, declarations, publicActionMarkers, progress);
    }

    public PublicMatchView withHistory(List<PublicActionView> actions,
            List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> declarations) {
        return new PublicMatchView(matchId, revision, sampledTick, phase, round, ticksRemaining, players, actions,
            publicRoster, publicParameters, tableLayout, meeting, clientTiming, result, declarations, paused,
            actionsHead, declarationsHead, publicActionMarkers, progress);
    }

    public boolean sameContent(PublicMatchView other) {
        return other != null && matchId.equals(other.matchId) && phase == other.phase && round == other.round && paused == other.paused
            && java.util.Objects.equals(actionsHead, other.actionsHead)
            && java.util.Objects.equals(declarationsHead, other.declarationsHead)
            && publicActionMarkers.equals(other.publicActionMarkers)
            && progress.equals(other.progress)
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
            publicActions, publicRoster, publicParameters, tableLayout, meeting, clientTiming, result, publicDeclarations, paused, actionsHead, declarationsHead, publicActionMarkers, progress);
    }
}
