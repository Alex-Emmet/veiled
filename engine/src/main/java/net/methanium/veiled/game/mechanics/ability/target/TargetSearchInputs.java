package net.methanium.veiled.game.mechanics.ability.target;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;

public final class TargetSearchInputs {
    private record Player(GamePlayer player, int role, long life, Team team, boolean publicLife) {
        boolean matches(GameSession session) {
            return role == player.roleGeneration() && life == player.lifeRevision() && team == TargetSearchInputs.team(player)
                && publicLife == session.presentation().publiclyAlive(player.id());
        }
    }

    private final MatchPhase phase;
    private final int round;
    private final long fact;
    private final List<GamePlayer> order;
    private final List<Player> players;

    public TargetSearchInputs(GameSession session) {
        phase = session.phase();
        round = session.round();
        fact = session.ledger().latestFactId();
        order = session.playersBySeat();
        players = new ArrayList<>(order.size());
        for (var player : order) {
            players.add(new Player(player, player.roleGeneration(), player.lifeRevision(),
                team(player), session.presentation().publiclyAlive(player.id())));
        }
    }

    private static Team team(GamePlayer player) {
        return player.role() == null ? null : player.effectiveTeam();
    }

    public List<GamePlayer> seats() { return order; }

    public boolean matches(GameSession session) {
        if (phase != session.phase() || round != session.round() || fact != session.ledger().latestFactId()
                || order != session.playersBySeat()) return false;
        return players.stream().allMatch(player -> player.matches(session));
    }
}
