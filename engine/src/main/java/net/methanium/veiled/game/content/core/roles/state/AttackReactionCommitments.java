package net.methanium.veiled.game.content.core.roles.state;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.life.AttackReception;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalAttempt;
import net.methanium.veiled.game.mechanics.action.effect.life.LethalPolicy;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

final class AttackReactionCommitments {
    private final GameSession session;
    private final Set<SelectedRoleState.Guard> consumedGuards = new HashSet<>();
    private final Set<SelectedRoleState.Retaliation> consumedRetaliations = new HashSet<>();

    AttackReactionCommitments(GameSession session) { this.session = session; }

    void reactToAttacks() {
        var attempts = session.ledger().factValues(AttackReception.class).stream().filter(attempt -> attempt.round() == session.round()).toList();
        for (var guard : session.ledger().factValues(SelectedRoleState.Guard.class)) {
            if (guard.round() != session.round() || consumedGuards.contains(guard)
                    || attempts.stream().noneMatch(attempt -> attempt.recipient().equals(guard.target())
                        && attempt.kind() == net.methanium.veiled.game.mechanics.death.model.AttackKind.DEMON_NIGHT_KILL)) continue;
            consumedGuards.add(guard);
            var evil = session.playersBySeat().stream().filter(GamePlayer::alive).filter(player -> player.effectiveTeam() == Team.BAD).toList();
            if (evil.isEmpty()) continue;
            var target = session.random().choose(evil);
            session.ledger().causalFact(session.factContext(), new SelectedRoleState.VigilantTriggered(guard, target.id()));
            session.statuses().apply(new StatusApplication(guard.source(), target.id(), CoreStatuses.POISONED, 1,
                new StatusLifetime.EndOfDay(session.round() + 1)), new EffectProvenance(guard.source(),
                    UUID.nameUUIDFromBytes(guard.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)), "vigilant_guard"));
        }
    }

    List<LethalAttempt> takeRetaliations() {
        var attempts = new ArrayList<LethalAttempt>();
        for (var retaliation : session.ledger().factValues(SelectedRoleState.Retaliation.class)) {
            if (retaliation.round() > session.round() || !consumedRetaliations.add(retaliation)) continue;
            var candidates = session.playersBySeat().stream().filter(GamePlayer::alive)
                .map(GamePlayer::id).filter(retaliation.voters()::contains).toList();
            UUID target = candidates.isEmpty() ? null : session.random().choose(candidates);
            session.ledger().causalFact(session.factContext(), new SelectedRoleState.RetaliationResolved(retaliation, target));
            if (target != null) attempts.add(new LethalAttempt(retaliation.source(), target, "vendetta_retaliation",
                net.methanium.veiled.game.mechanics.death.model.AttackKind.ABILITY_KILL, LethalPolicy.NORMAL, retaliation.role()));
        }
        return attempts;
    }

    boolean hasPendingRetaliation() {
        return session.ledger().factValues(SelectedRoleState.Retaliation.class).stream().anyMatch(retaliation -> !consumedRetaliations.contains(retaliation)
            && retaliation.voters().stream().anyMatch(id -> session.player(id).alive()));
    }

}
