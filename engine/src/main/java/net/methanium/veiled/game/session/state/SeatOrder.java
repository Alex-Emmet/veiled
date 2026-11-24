package net.methanium.veiled.game.session.state;

import java.util.Comparator;
import java.util.List;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class SeatOrder {
    private final List<GamePlayer> players;
    private final int[] seats;
    private List<GamePlayer> ordered;

    SeatOrder(List<GamePlayer> players) {
        this.players = players;
        seats = new int[players.size()];
    }

    List<GamePlayer> current() {
        boolean changed = ordered == null;
        for (int index = 0; index < seats.length; index++) {
            int seat = players.get(index).seatIndex();
            changed |= seats[index] != seat;
            seats[index] = seat;
        }

        if (changed) {
            ordered = players.stream().sorted(Comparator.comparingInt(GamePlayer::seatIndex)
                .thenComparing(GamePlayer::id)).toList();
        }

        return ordered;
    }
}
