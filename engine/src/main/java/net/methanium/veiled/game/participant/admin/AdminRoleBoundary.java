package net.methanium.veiled.game.participant.admin;

import net.methanium.veiled.game.session.state.*;

import java.util.Optional;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.mechanics.resolution.ResolutionStatus;

public final class AdminRoleBoundary {
    private AdminRoleBoundary() {}
    public static Optional<AdminResult> rejection(GameSession session) {
        if (session.resolution().status() == ResolutionStatus.FAILED)
            return Optional.of(AdminResult.rejected(AdminResult.Code.FAILED, "RESOLUTION_FAILED"));
        if (session.phase() == MatchPhase.GAME_END)
            return Optional.of(AdminResult.rejected(AdminResult.Code.UNAVAILABLE, "MATCH_ENDED"));
        if (!session.resolution().stable()) return Optional.of(AdminResult.rejected(AdminResult.Code.LOCKED, "RESOLUTION_UNSETTLED"));
        boolean allowed = session.phase() == MatchPhase.FREE_DAY || session.phase() == MatchPhase.MEETING
            && session.meeting().state() == MeetingState.DISCUSSION;
        return allowed ? Optional.empty() : Optional.of(AdminResult.rejected(AdminResult.Code.LOCKED, "ROLE_CHANGE_BOUNDARY_REQUIRED"));
    }
}
