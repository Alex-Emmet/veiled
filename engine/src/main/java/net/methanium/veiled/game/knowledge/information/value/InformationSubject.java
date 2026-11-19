package net.methanium.veiled.game.knowledge.information.value;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

public sealed interface InformationSubject {
    record None() implements InformationSubject {}
    record Player(UUID player) implements InformationSubject {
        public Player { Objects.requireNonNull(player); }
    }
    record Players(List<UUID> players) implements InformationSubject {
        public Players {
            players = List.copyOf(players);
            if (players.size() < 2 || players.stream().distinct().count() != players.size()) {
                throw new IllegalArgumentException("A multi-player subject requires distinct players");
            }
        }
    }

    static InformationSubject of(UUID player) {
        return player == null ? new None() : new Player(player);
    }

    static InformationSubject none() { return new None(); }
    static InformationSubject player(UUID player) { return new Player(player); }
    static InformationSubject players(java.util.Collection<UUID> players) { return new Players(List.copyOf(players)); }

    default List<UUID> players() {
        return switch (this) {
            case None ignored -> List.of();
            case Player single -> List.of(single.player());
            case Players multiple -> multiple.players();
        };
    }
}
