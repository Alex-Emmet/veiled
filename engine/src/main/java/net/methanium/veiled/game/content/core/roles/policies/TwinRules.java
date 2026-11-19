package net.methanium.veiled.game.content.core.roles.policies;

import net.methanium.veiled.game.mechanics.win.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.rules.DeathInterception;
import net.methanium.veiled.game.mechanics.death.rules.DeathInterceptor;
import net.methanium.veiled.game.mechanics.meeting.voting.state.FirstYesVoteRule;
import net.methanium.veiled.game.mechanics.meeting.VoteModifier;

public final class TwinRules {
    private TwinRules() {}

    public record TwinPair(UUID good, UUID evil) implements net.methanium.veiled.game.history.HistoryFact {}
    public static boolean twinsVeto(net.methanium.veiled.game.mechanics.win.model.WinClaim claim, net.methanium.veiled.game.session.state.GameSession session) {
        if (claim.winningTeam() != net.methanium.veiled.game.content.role.definition.Team.GOOD) return false;
        return session.ledger().timeline().stream().map(fact -> fact.value())
            .filter(TwinPair.class::isInstance).map(TwinPair.class::cast).anyMatch(pair -> {
                var good = session.player(pair.good());
                var evil = session.player(pair.evil());
                return good.alive() && evil.alive() && good.role().definition().id().equals("good_twin")
                    && evil.role().definition().id().equals("evil_twin");
            });
    }
}
