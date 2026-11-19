package net.methanium.veiled.game.participant.player;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;

public final class SeatService {
    private final GameSession session;

    public SeatService(GameSession session) { this.session = session; }
    public List<GamePlayer> clockwise() { return session.playersBySeat(); }

    public GamePlayer nextAlive(GamePlayer from) { return searchAlive(from, 1); }
    public GamePlayer previousAlive(GamePlayer from) { return searchAlive(from, -1); }

    public int clockwiseDistance(UUID from, UUID to) {
        List<GamePlayer> players = clockwise();
        return Math.floorMod(players.indexOf(session.player(to)) - players.indexOf(session.player(from)), players.size());
    }

    public int circularDistance(UUID from, UUID to) {
        return Math.min(clockwiseDistance(from, to), clockwiseDistance(to, from));
    }

    private GamePlayer searchAlive(GamePlayer from, int direction) {
        List<GamePlayer> players = clockwise();
        int fromIndex = players.indexOf(from);
        for (int offset = 1; offset < players.size(); offset++) {
            GamePlayer player = players.get(Math.floorMod(fromIndex + direction * offset, players.size()));
            if (player.alive()) return player;
        }
        return from;
    }
}
