package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

public record ResultContribution(long eventId, String presentationId, Kind kind,
        HistoricalIdentity actor, List<HistoricalIdentity> subjects, List<Long> evidenceFactIds) {
    public ResultContribution { subjects = List.copyOf(subjects); evidenceFactIds = List.copyOf(evidenceFactIds); }
    public enum Kind { SUCCESSION, TRANSFER, WIN_BLOCKED, WIN_RELEASED, EXECUTION_PREVENTED,
        ACTION_DEFERRED, OBJECTIVE_CHANGED, REGISTRATION_USED, DECISIVE_CLAIM }
}
