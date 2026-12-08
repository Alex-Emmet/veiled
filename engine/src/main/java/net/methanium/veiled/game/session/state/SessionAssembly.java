package net.methanium.veiled.game.session.state;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;
import net.methanium.veiled.game.content.role.roster.model.RosterScenario;
import net.methanium.veiled.game.items.item.MatchItemSystems;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.contract.MatchHost;
import net.methanium.veiled.game.session.random.MatchRandomStreams;
import net.methanium.veiled.game.session.random.RandomDomain;

record SessionAssembly(MatchParameters parameters, List<RosterScenario> scenarios,
        MatchRandomStreams random, MatchItemSystems items) {
    static SessionAssembly prepare(MatchId match, GameConfig config, RosterConfiguration roster,
            Map<UUID, GamePlayer> players, long seed, MatchHost host, List<RosterScenario> scenarios) {
        var parameters = MatchParameters.snapshot(config, roster);
        if (scenarios.isEmpty()) throw new IllegalArgumentException("Match was created with no legal public roster scenario.");
        var random = new MatchRandomStreams(seed);
        var items = new MatchItemSystems(match.value(), parameters.economy(), players.size(), players.keySet(), seed,
            random.stream(RandomDomain.FORENSICS), random.stream(RandomDomain.ECONOMY),
            host.photographRepository(match.value()), host::requireOwnerThread);
        items.shop().advancePurchaseDay(0);
        return new SessionAssembly(parameters, scenarios, random, items);
    }
}
