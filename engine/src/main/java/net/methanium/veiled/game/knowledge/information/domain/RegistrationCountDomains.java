package net.methanium.veiled.game.knowledge.information.domain;

import net.methanium.veiled.game.knowledge.information.publicmodel.*;
import net.methanium.veiled.game.knowledge.information.value.*;

import net.methanium.veiled.game.session.state.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.content.role.definition.Team;

public final class RegistrationCountDomains {
    private RegistrationCountDomains() {}

    public static InformationDomain evilPlayers(UUID observer, List<UUID> players) {
        var subjects = List.copyOf(players);
        return (session, request) -> {
            var values = new ArrayList<InformationValue>();
            for (int count = 0; count <= subjects.size(); count++) {
                if (possible(session, observer, subjects, new boolean[subjects.size()], 0, count))
                    values.add(InformationValue.integer(count));
            }
            return List.copyOf(values);
        };
    }

    private static boolean possible(GameSession session, UUID observer, List<UUID> players,
            boolean[] evil, int index, int remaining) {
        if (remaining < 0 || remaining > players.size() - index) return false;
        if (index == players.size()) {
            var world = new PublicWorldQuery(session, observer);
            for (int subject = 0; subject < players.size(); subject++) {
                boolean bad = evil[subject];
                world.registration(players.get(subject), identity -> (identity.team() == Team.BAD) == bad);
            }
            return world.possible();
        }
        evil[index] = false;
        if (possible(session, observer, players, evil, index + 1, remaining)) return true;
        evil[index] = true;
        return possible(session, observer, players, evil, index + 1, remaining - 1);
    }
}
