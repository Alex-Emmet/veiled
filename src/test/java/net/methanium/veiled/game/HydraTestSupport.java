package net.methanium.veiled.game;

import java.util.Arrays;
import java.util.UUID;

import net.methanium.veiled.game.ability.AbilityTarget;
import net.methanium.veiled.game.action.AbilityExecutor;
import net.methanium.veiled.game.action.NightResolver;

final class HydraTestSupport {
    private HydraTestSupport() {}

    static GameSession hydraSession(String... roles) {
        var session = ExpandedRoleTestSupport.session(roles);
        for (var player : session.players()) {
            player.role().definition().setupHook().initialSetup(session, player, player.role());
        }
        return session;
    }

    static UUID decisionId(GameSession session, int participant) {
        return session.collectiveNightActions().viewsFor(session.players().get(participant).id()).getFirst().instanceId();
    }

    static void choose(GameSession session, int participant, int... targets) {
        session.selectAbility(session.players().get(participant).id(), decisionId(session, participant),
            new AbilityTarget.PlayerListTarget(Arrays.stream(targets).mapToObj(index -> session.players().get(index).id()).toList()));
    }

    static void resolveNight(GameSession session) {
        if (session.phase() == MatchPhase.NIGHT_SELECTION) session.forceCloseNightSelection();
        new NightResolver(session, new AbilityExecutor(session), session.effects()).resolve(session.actions().lockAllAndSnapshot());
    }
}
