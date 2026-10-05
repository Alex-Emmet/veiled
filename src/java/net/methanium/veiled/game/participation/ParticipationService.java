package net.methanium.veiled.game.participation;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.player.GamePlayer;

public final class ParticipationService {
    private final GameSession session;

    public ParticipationService(GameSession session) { this.session = session; }

    public boolean canNominate(GamePlayer player) { return !devoured(player); }
    public boolean contributesVote(GamePlayer player) { return player.alive() && !devoured(player); }
    public boolean canSpendDeadYes(GamePlayer player) { return !player.alive() && !devoured(player); }
    public boolean countsTowardVoteThreshold(GamePlayer player) { return contributesVote(player); }
    public boolean canCallEarlyEnd(GamePlayer player) { return contributesVote(player); }
    public boolean devoured(GamePlayer player) { return devouredStatus(player); }

    private boolean devouredStatus(GamePlayer player) {
        return session.statuses().find(player, CoreStatuses.DEVOURED).isPresent();
    }
}
