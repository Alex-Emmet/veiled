package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

public final class RegistrationCountDomains {
    private RegistrationCountDomains() {}

    public static InformationDomain evilPlayers(UUID observer, List<UUID> players) {
        var subjects = List.copyOf(players);
        return InputInformationDomain.resumable((session, request) -> PublicWorldQuery.beginCapture(session, observer, Set.of())
            .map(world -> new EvilPlayersInputs(world, subjects)));
    }

    record EvilPlayersInputs(PublicWorldQuery.Inputs world, List<UUID> subjects) implements DomainInputs {
        EvilPlayersInputs {
            subjects = List.copyOf(subjects);
        }

        // Each count is possible when some complete joint assignment with that many Evil subjects is possible.
        @Override
        public ExactWork<List<InformationValue>> beginEnumeration() {
            return DomainSearch.filter(IntStream.rangeClosed(0, subjects.size()).iterator(),
                count -> DomainSearch.any(new PlayerCombinations(subjects, count), evil -> {
                    var query = new PublicWorldQuery(world);
                    var bad = Set.copyOf(evil);
                    subjects.forEach(subject -> query.registration(subject,
                        identity -> (identity.team() == Team.BAD) == bad.contains(subject)));
                    return query.beginWork();
                }), InformationValue::integer);
        }
    }
}
