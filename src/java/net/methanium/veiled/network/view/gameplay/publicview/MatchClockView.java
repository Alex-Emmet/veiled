package net.methanium.veiled.network.view.gameplay.publicview;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.UUID;

/** Timing samples reference an existing public revision and contain no private state. */
public record MatchClockView(UUID matchId, long publicRevision, long sampledTick,
        long ticksRemaining, long meetingRemainingTicks) {
    public MatchClockView {
        if (publicRevision < 0) throw new IllegalArgumentException("Negative public revision");
    }
    public MatchClockView(PublicMatchView view) {
        this(view.matchId(), view.revision(), view.sampledTick(), view.ticksRemaining(), view.meeting().meetingRemainingTicks());
    }

    public PublicMatchView applyTo(PublicMatchView view) {
        if (view == null || !matchId.equals(view.matchId()) || publicRevision != view.revision()
                || sampledTick < view.sampledTick()) return view;
        if (sampledTick == view.sampledTick() && ticksRemaining == view.ticksRemaining()
                && meetingRemainingTicks == view.meeting().meetingRemainingTicks()) return view;
        var meeting = view.meeting();
        return new PublicMatchView(matchId, publicRevision, sampledTick, view.phase(), view.round(), ticksRemaining,
            view.players(), view.publicActions(), view.publicRoster(), view.publicParameters(), view.tableLayout(),
            new MeetingPublicView(meeting.state(), meeting.currentNominee(), meeting.boardOccupants(),
                meetingRemainingTicks, meeting.nominationEndTick()),
            view.clientTiming(), view.result(), view.publicDeclarations(), view.paused(), view.actionsHead(), view.declarationsHead(), view.publicActionMarkers(), view.progress());
    }
}
