package net.methanium.veiled.game.mechanics.status;

import net.methanium.veiled.game.session.state.*;

import java.util.Iterator;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import java.util.Optional;

public final class StatusService {
    private final GameSession session;

    public StatusService(GameSession session) {
        this.session = session;
    }

    public boolean apply(StatusApplication application, EffectProvenance provenance) {
        if (!application.source().equals(provenance.actor())) {
            throw new IllegalArgumentException("Status source does not match effect provenance");
        }
        GamePlayer target = session.player(application.target());
        if (application.status().flags().contains(StatusFlag.POISONED) && hasFlag(target, StatusFlag.POISON_IMMUNE)) return false;
        target.statuses().removeIf(status -> status.definition().equals(application.status())
            && status.source().actor().equals(application.source()));
        target.statuses().add(new StatusInstance(application.status(), provenance, session.round(), application.duration(), application.lifetime()));
        session.audit("status_applied", application.target() + ":" + application.status().id());
        return true;
    }

    public Optional<StatusInstance> find(GamePlayer player, StatusDefinition definition) {
        return player.statuses().stream().filter(status -> status.definition().equals(definition)).findFirst();
    }

    public Optional<StatusInstance> find(GamePlayer player, StatusDefinition definition, java.util.UUID source) {
        return player.statuses().stream().filter(status -> status.definition().equals(definition)
            && status.source().actor().equals(source)).findFirst();
    }

    public void remove(GamePlayer player, StatusDefinition definition) {
        player.statuses().removeIf(status -> status.definition().equals(definition));
    }

    public void remove(GamePlayer player, StatusDefinition definition, java.util.UUID source) {
        player.statuses().removeIf(status -> status.definition().equals(definition)
            && status.source().actor().equals(source));
    }

    public void remove(GamePlayer player, StatusDefinition definition, java.util.UUID source, int appliedRound) {
        player.statuses().removeIf(status -> status.definition().equals(definition)
            && status.source().actor().equals(source) && status.appliedRound() == appliedRound);
    }

    public boolean hasFlag(GamePlayer player, StatusFlag flag) {
        return player.statuses().stream()
            .anyMatch(status -> status.definition().flags().contains(flag));
    }

    public void expire(StatusExpiry expiry) {
        session.suppressions().expire(expiry);
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().removeIf(status -> status.lifetime() instanceof StatusLifetime.DefinitionDefault
                && status.definition().expiry() == expiry);
            if (removed) session.audit("status_expired", player.id() + ":" + expiry);
        }
    }

    public void expireEndOfDay(int round) {
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().removeIf(status -> status.lifetime() instanceof StatusLifetime.EndOfDay end
                && end.round() == round);
            if (removed) session.audit("status_expired", player.id() + ":END_OF_DAY:" + round);
        }
    }

    public void expireAfterNightStep(int round, net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep step) {
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().removeIf(status -> status.lifetime() instanceof StatusLifetime.AfterNightStep after
                && session.schedule().isDue(
                    net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(after.round(), after.step()),
                    net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(round, step)));
            if (removed) session.audit("status_expired", player.id() + ":" + step + ":" + round);
        }
    }

    public void expireSourceDeath(java.util.UUID sourceActor) {
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().removeIf(status ->
                status.lifetime() instanceof StatusLifetime.SourceDeath
                    && status.source().actor().equals(sourceActor));
            if (removed) session.audit("status_source_expired", sourceActor + ":" + player.id());
        }
    }

    public void advanceRound() {
        for (GamePlayer player : session.players()) {
            Iterator<StatusInstance> iterator = player.statuses().iterator();
            while (iterator.hasNext()) {
                StatusInstance status = iterator.next();
                if (status.definition().expiry() != StatusExpiry.AFTER_ROUNDS) continue;
                status.decrementRound();
                if (status.remainingRounds() <= 0) {
                    session.audit("status_expired", player.id() + ":" + status.definition().id());
                    iterator.remove();
                }
            }
        }
    }
}
