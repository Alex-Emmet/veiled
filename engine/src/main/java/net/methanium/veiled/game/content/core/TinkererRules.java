package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.Team;

final class TinkererRules {
    private TinkererRules() {}

    static int livingGoodPlayers(GameSession session) {
        return Math.toIntExact(session.players().stream()
            .filter(GamePlayer::alive)
            .filter(player -> player.role() != null)
            .filter(player -> player.effectiveTeam() == Team.GOOD)
            .count());
    }

    static double deathChance(GameSession session) {
        return deathChance(session.players().size(), livingGoodPlayers(session));
    }

    static double deathChance(int startingPlayers, int livingGoodPlayers) {
        if (startingPlayers <= 0) {
            throw new IllegalArgumentException(
                "Tinkerer death chance requires at least one starting player");
        }
        if (livingGoodPlayers < 0 || livingGoodPlayers > startingPlayers) {
            throw new IllegalArgumentException(
                "Living Good player count is outside the valid range");
        }
        return 1.0 / (startingPlayers + livingGoodPlayers + 1.0);
    }

    static boolean deathCheckTriggers(GameSession session) {
        return session.random(RandomDomain.ROLE_TRIGGER).chance(deathChance(session));
    }
}
