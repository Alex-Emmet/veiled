package net.methanium.veiled.game.participant.participation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.participant.player.GamePlayer;

public final class ParticipationService {
    private final GameSession session;

    public ParticipationService(GameSession session) { this.session = session; }

    /*
     * Devouring must not change visible public-action availability: Devoured
     * players keep nominating and calling early ends, otherwise the hidden
     * status would leak through disappearing interactions.
     */
    public boolean canNominate(GamePlayer player) { return player.alive(); }
    public boolean contributesVote(GamePlayer player) { return player.alive() && !devoured(player); }
    public boolean canSpendDeadYes(GamePlayer player) { return !player.alive() && !devoured(player); }
    public boolean countsTowardVoteThreshold(GamePlayer player) { return contributesVote(player); }
    public boolean canCallEarlyEnd(GamePlayer player) { return player.alive(); }
    public boolean devoured(GamePlayer player) { return devouredStatus(player); }

    private boolean devouredStatus(GamePlayer player) {
        return session.statuses().find(player, CoreStatuses.DEVOURED).isPresent();
    }
}
