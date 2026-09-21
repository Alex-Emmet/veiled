package net.methanium.veiled.game.player;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;

public final class SeatService {
    private final GameSession session;

    public SeatService(GameSession session) { this.session = session; }
    public List<GamePlayer> clockwise() { return session.playersBySeat(); }

    public GamePlayer nextAlive(GamePlayer from) { return searchAlive(from, 1); }
    public GamePlayer previousAlive(GamePlayer from) { return searchAlive(from, -1); }

    public int clockwiseDistance(UUID from, UUID to) {
        return Math.floorMod(session.player(to).seatIndex() - session.player(from).seatIndex(), session.players().size());
    }

    public int circularDistance(UUID from, UUID to) {
        return Math.min(clockwiseDistance(from, to), clockwiseDistance(to, from));
    }

    private GamePlayer searchAlive(GamePlayer from, int direction) {
        List<GamePlayer> players = clockwise();
        for (int offset = 1; offset < players.size(); offset++) {
            GamePlayer player = players.get(Math.floorMod(from.seatIndex() + direction * offset, players.size()));
            if (player.alive()) return player;
        }
        return from;
    }
}
