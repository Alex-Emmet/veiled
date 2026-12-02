package net.methanium.veiled.game.participant.player;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;
import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;

public final class SeatService {
    private final GameSession session;

    public SeatService(GameSession session) { this.session = session; }
    public List<GamePlayer> clockwise() { return session.playersBySeat(); }

    public GamePlayer nextAlive(GamePlayer from) { return nextMatching(from, GamePlayer::alive); }
    public GamePlayer previousAlive(GamePlayer from) { return previousMatching(from, GamePlayer::alive); }

    public GamePlayer nextMatching(GamePlayer from, Predicate<GamePlayer> included) {
        return search(from, 1, included);
    }

    public GamePlayer previousMatching(GamePlayer from, Predicate<GamePlayer> included) {
        return search(from, -1, included);
    }

    public int clockwiseDistance(UUID from, UUID to) {
        List<GamePlayer> players = clockwise();
        return Math.floorMod(players.indexOf(session.player(to)) - players.indexOf(session.player(from)), players.size());
    }

    public int circularDistance(UUID from, UUID to) {
        return Math.min(clockwiseDistance(from, to), clockwiseDistance(to, from));
    }

    private GamePlayer search(GamePlayer from, int direction, Predicate<GamePlayer> included) {
        List<GamePlayer> players = clockwise();
        int fromIndex = players.indexOf(from);
        for (int offset = 1; offset < players.size(); offset++) {
            GamePlayer player = players.get(Math.floorMod(fromIndex + direction * offset, players.size()));
            if (included.test(player)) return player;
        }
        return from;
    }
}
