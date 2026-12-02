package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.knowledge.information.publicmodel.PublicWorldQuery;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

// A null mechanical value is the explicit synchronous candidates(session, null) convenience.
public record NobleInputs(PublicWorldQuery.Inputs world, List<UUID> eligible,
        InformationValue mechanicalValue) implements DomainInputs.Streaming {
    public NobleInputs {
        Objects.requireNonNull(world);
        eligible = InformationDomains.requirePlayers(eligible, 3);
    }

    @Override
    public ExactWork<Void> beginVisit(Function<InformationValue, ExactWork<Void>> visitor) {
        return DomainSearch.visit(
            new PlayerCombinations(eligible, 3),
            triple -> DomainSearch.any(triple.iterator(), evil -> {
                var query = new PublicWorldQuery(world);
                for (UUID player : triple) {
                    Team expected = player.equals(evil) ? Team.BAD : Team.GOOD;
                    query.registration(player, identity -> identity.team() == expected);
                }
                return query.beginWork();
            }),
            players -> InformationDomains.presentPlayers(players, mechanicalValue), visitor);
    }
}
