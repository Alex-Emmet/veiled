package net.methanium.veiled.game.role.attack;

import net.methanium.veiled.game.mechanics.action.NightAdmissionTestAccess;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import java.util.Arrays;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityExecutor;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;

public final class HydraTestSupport {
    private HydraTestSupport() {}

    public static GameSession hydraSession(String... roles) {
        var session = ExpandedRoleTestSupport.session(roles);
        for (var player : session.players()) {
            player.role().definition().setupHook().initialSetup(session, player, player.role());
        }
        return session;
    }

    public static UUID decisionId(GameSession session, int participant) {
        return session.collectiveNightActions().viewsFor(session.players().get(participant).id()).getFirst().instanceId();
    }

    public static void choose(GameSession session, int participant, int... targets) {
        session.selectAbility(session.players().get(participant).id(), decisionId(session, participant),
            new AbilityTarget.PlayerListTarget(Arrays.stream(targets).mapToObj(index -> session.players().get(index).id()).toList()));
    }

    public static void resolveNight(GameSession session) {
        if (session.phase() == MatchPhase.NIGHT_SELECTION) session.forceCloseNightSelection();
        new NightResolver(session, new AbilityExecutor(session), session.effects()).resolve(NightAdmissionTestAccess.lockAllAndSnapshot(session));
    }
}
