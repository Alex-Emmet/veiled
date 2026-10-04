package net.methanium.veiled.game.core;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.RandomDomain;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.role.Team;

final class TinkererRules {
    private TinkererRules() {}

    static int livingGoodPlayers(GameSession session) {
        return Math.toIntExact(session.players().stream()
            .filter(GamePlayer::alive)
            .filter(player -> player.role() != null)
            .filter(player -> player.role().definition().team() == Team.GOOD)
            .count());
    }

    static double deathChance(GameSession session) {
        int players = session.players().size();
        int livingGood = livingGoodPlayers(session);
        if (players <= 0) {
            throw new IllegalStateException("Tinkerer death check requires at least one starting player");
        }
        return 1.0 - (1.0 - 1.0 / players) * (1.0 - 1.0 / (livingGood + 1.0));
    }

    static boolean deathCheckTriggers(GameSession session) {
        return session.random(RandomDomain.ROLE_TRIGGER).chance(deathChance(session));
    }
}
