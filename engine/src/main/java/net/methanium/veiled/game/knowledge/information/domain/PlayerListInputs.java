package net.methanium.veiled.game.knowledge.information.domain;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.knowledge.information.search.DomainSearch;
import net.methanium.veiled.game.knowledge.information.search.PlayerCombinations;
import net.methanium.veiled.game.knowledge.information.value.InformationValue;
import net.methanium.veiled.game.mechanics.resolution.ExactWork;

record PlayerListInputs(List<UUID> eligible, int amount, InformationValue truth) implements DomainInputs {
    PlayerListInputs {
        eligible = InformationDomains.requirePlayers(eligible, amount);
    }

    @Override
    public ExactWork<List<InformationValue>> beginEnumeration() {
        return DomainSearch.filter(new PlayerCombinations(eligible, amount), ignored -> ExactWork.completed(true),
            players -> InformationDomains.presentPlayers(players, truth));
    }
}
