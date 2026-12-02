package net.methanium.veiled.game.mechanics.status;

import net.methanium.veiled.game.session.state.*;

import java.util.AbstractList;
import java.util.ArrayList;
import java.util.List;
import java.util.RandomAccess;
import java.util.function.Predicate;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication;
import net.methanium.veiled.game.mechanics.action.resolution.EffectProvenance;
import net.methanium.veiled.game.participant.player.GamePlayer;
import java.util.Optional;

public final class StatusService {
    public static final class PlayerStatuses extends AbstractList<StatusInstance> implements RandomAccess {
        private final List<StatusInstance> values;

        public PlayerStatuses(List<StatusInstance> initial) {
            values = new ArrayList<>(initial);
        }

        @Override public StatusInstance get(int index) { return values.get(index); }
        @Override public int size() { return values.size(); }
    }

    private final GameSession session;

    public StatusService(GameSession session) {
        this.session = session;
    }

    public boolean apply(StatusApplication application, EffectProvenance provenance) {
        return apply(application, provenance, () -> {});
    }

    public boolean apply(StatusApplication application, EffectProvenance provenance, Runnable committed) {
        session.host().requireOwnerThread();
        if (!application.source().equals(provenance.actor())) {
            throw new IllegalArgumentException("Status source does not match effect provenance");
        }
        GamePlayer target = session.player(application.target());
        if (application.status().flags().contains(StatusFlag.POISONED) && hasFlag(target, StatusFlag.POISON_IMMUNE)) return false;
        var instance = new StatusInstance(application.status(), provenance, session.round(), application.duration(), application.lifetime());
        var statuses = target.statuses().values;
        statuses.removeIf(status -> status.definition().equals(application.status())
            && status.source().actor().equals(application.source()));
        statuses.add(instance);
        committed.run();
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
        removeMatching(player, status -> status.definition().equals(definition));
    }

    public void remove(GamePlayer player, StatusDefinition definition, java.util.UUID source) {
        removeMatching(player, status -> status.definition().equals(definition)
            && status.source().actor().equals(source));
    }

    public void remove(GamePlayer player, StatusDefinition definition, java.util.UUID source, int appliedRound) {
        removeMatching(player, status -> status.definition().equals(definition)
            && status.source().actor().equals(source) && status.appliedRound() == appliedRound);
    }

    private void removeMatching(GamePlayer player, Predicate<StatusInstance> matches) {
        session.host().requireOwnerThread();
        player.statuses().values.removeIf(matches);
    }

    public boolean hasFlag(GamePlayer player, StatusFlag flag) {
        return player.statuses().stream()
            .anyMatch(status -> status.definition().flags().contains(flag));
    }

    public void expire(StatusExpiry expiry) {
        session.host().requireOwnerThread();
        session.suppressions().expire(expiry);
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().values.removeIf(status -> status.lifetime() instanceof StatusLifetime.DefinitionDefault
                && status.definition().expiry() == expiry);
            if (removed) session.audit("status_expired", player.id() + ":" + expiry);
        }
    }

    public void expireEndOfDay(int round) {
        session.host().requireOwnerThread();
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().values.removeIf(status -> status.lifetime() instanceof StatusLifetime.EndOfDay end
                && end.round() == round);
            if (removed) session.audit("status_expired", player.id() + ":END_OF_DAY:" + round);
        }
    }

    public void expireAfterNightStep(int round, net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep step) {
        session.host().requireOwnerThread();
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().values.removeIf(status -> status.lifetime() instanceof StatusLifetime.AfterNightStep after
                && session.schedule().isDue(
                    net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(after.round(), after.step()),
                    net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence.nightStep(round, step)));
            if (removed) session.audit("status_expired", player.id() + ":" + step + ":" + round);
        }
    }

    public void expireSourceDeath(java.util.UUID sourceActor) {
        session.host().requireOwnerThread();
        for (GamePlayer player : session.players()) {
            boolean removed = player.statuses().values.removeIf(status ->
                status.lifetime() instanceof StatusLifetime.SourceDeath
                    && status.source().actor().equals(sourceActor));
            if (removed) session.audit("status_source_expired", sourceActor + ":" + player.id());
        }
    }

    public void advanceRound() {
        session.host().requireOwnerThread();
        for (GamePlayer player : session.players()) {
            var iterator = player.statuses().values.listIterator();
            while (iterator.hasNext()) {
                StatusInstance status = iterator.next();
                if (status.definition().expiry() != StatusExpiry.AFTER_ROUNDS) continue;
                if (status.remainingRounds() <= 1) {
                    session.audit("status_expired", player.id() + ":" + status.definition().id());
                    iterator.remove();
                } else {
                    iterator.set(status.afterRound());
                }
            }
        }
    }
}
