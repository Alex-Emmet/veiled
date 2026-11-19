package net.methanium.veiled.game.mechanics.win.evidence;

import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.history.action.ResultContextRecord;
import net.methanium.veiled.game.history.role.HistoricalIdentity;

import java.util.*;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.history.*;
import net.methanium.veiled.game.history.action.ResultContextRecord.Kind;
import net.methanium.veiled.game.content.role.definition.*;
import net.methanium.veiled.game.content.role.transition.*;
import net.methanium.veiled.game.content.role.setup.*;
import net.methanium.veiled.game.content.role.roster.model.*;
import net.methanium.veiled.game.content.role.roster.search.*;
import net.methanium.veiled.game.content.role.roster.calibration.*;
import net.methanium.veiled.game.mechanics.status.StatusFlag;

// One recorder per match; stable checkpoints do not append duplicates each tick.
public final class ResultContextRecorder {
    private final Set<ResultContextRecord> recorded = new HashSet<>();
    public void record(GameSession session, WinEvaluation evaluation) {
        var facts = session.ledger().timeline();
        for (var blocked : evaluation.blockedClaims()) if (blocked.blockers().stream().anyMatch(blocker -> blocker.id().equals("vendetta_pending"))) {
            for (var fact : facts) if (fact.value() instanceof net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.Retaliation retaliation
                    && facts.stream().noneMatch(other -> other.value() instanceof net.methanium.veiled.game.content.core.roles.state.SelectedRoleState.RetaliationResolved resolved
                        && resolved.commitment().equals(retaliation))) {
                var owner = session.findPlayer(retaliation.source());
                if (owner != null) append(session, new ResultContextRecord(Kind.VENDETTA_HOLD, HistoricalIdentity.from(owner),
                    blocked.claim().ownerIdentity() == null ? List.of() : List.of(blocked.claim().ownerIdentity()), List.of(fact.id()), blocked.claim().ruleId()));
            }
        }
        long living = session.players().stream().filter(player -> player.alive()).count();
        boolean anotherEnding = evaluation.candidates().stream().anyMatch(claim -> claim.ruleId().equals(StandardWinRules.BAD_FINAL_THREE_ID));
        if (evaluation.decision().isEmpty() && living <= 3 && !anotherEnding) for (var player : session.playersBySeat()) {
            if (!player.alive() || player.role() == null || session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES)) continue;
            String role = player.role().functionalDefinition().id();
            Kind kind = role.equals("general") ? Kind.GENERAL_OBJECTIVE : role.equals("hitman") ? Kind.HITMAN_UNFINISHED : null;
            if (kind != null) append(session, new ResultContextRecord(kind, HistoricalIdentity.from(player), List.of(), List.of(),
                role.equals("general") ? "general_deadline" : "hitman_contract_complete"));
        }
        for (var player : session.playersBySeat()) {
            if (player.role() == null || !session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES)) continue;
            var source = player.statuses().stream().filter(status -> status.definition().id().equals("devoured")).findFirst().orElse(null);
            if (source == null) continue;
            var actor = session.findPlayer(source.source().actor());
            if (actor == null) continue;
            for (var rule : player.role().functionalDefinition().winRules()) {
                if (rule.dudPolicy() == RoleEffectDudPolicy.UNAFFECTED) continue;
                append(session, new ResultContextRecord(Kind.ABILITY_DEVOURED, HistoricalIdentity.from(actor),
                    List.of(HistoricalIdentity.from(player)), List.of(), rule.id()));
            }
        }
    }
    private void append(GameSession session, ResultContextRecord record) {
        if (recorded.add(record)) session.ledger().causalFact(session.factContext(), record);
    }
}
