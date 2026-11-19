package net.methanium.veiled.game.mechanics.event;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.UUID;
import java.util.List;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;
import net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep;

public sealed interface GameEvent {
    record GameStarted()
        implements GameEvent {}

    record MorningStarted(int round)
        implements GameEvent {}

    record MeetingStarted(int round) implements GameEvent {}

    record EveningStarted(int round)
        implements GameEvent {}

    record PlayerDied(DeathRecord death) implements GameEvent {
        public UUID player() { return death.victim(); }
        public DeathCause cause() { return death.cause(); }
        public net.methanium.veiled.game.session.state.MatchPhase phase() { return death.phase(); }
        public java.util.List<net.methanium.veiled.game.mechanics.death.model.DeathSource> sources() { return death.sources(); }
        public net.methanium.veiled.game.history.role.RoleSnapshot victimRole() { return death.victimRole(); }
        public int livingBeforeBatch() { return death.livingBeforeBatch(); }
        public int livingAfterBatch() { return death.livingAfterBatch(); }
        public boolean causedByInstigatorKill() { return death.causedByInstigatorKill(); }
    }

    record AbilityResolved(UUID actor, UUID abilityInstanceId, String abilityId,
            List<UUID> explicitTargets) implements GameEvent {
        public AbilityResolved {
            java.util.Objects.requireNonNull(actor);
            java.util.Objects.requireNonNull(abilityInstanceId);
            java.util.Objects.requireNonNull(abilityId);
            explicitTargets = List.copyOf(explicitTargets);
        }
        public boolean targets(UUID playerId) { return explicitTargets.contains(playerId); }
    }

    record EarlyEndCalled(UUID caller) implements GameEvent {}

    record DeathsFinalized(List<DeathRecord> deaths) implements GameEvent {
        public DeathsFinalized {
            deaths = List.copyOf(deaths);
            if (deaths.isEmpty()) throw new IllegalArgumentException("DeathsFinalized requires at least one death");
            long batchId = deaths.getFirst().batchId();
            if (deaths.stream().anyMatch(death -> death.batchId() != batchId)) {
                throw new IllegalArgumentException("DeathsFinalized must contain one death batch");
            }
        }
        public long batchId() { return deaths.getFirst().batchId(); }
    }

    /** Emitted only after an execution killed its target and its immediate effects and prompts have settled. */
    record PlayerExecuted(net.methanium.veiled.game.history.life.ExecutionRecord execution) implements GameEvent {
        public PlayerExecuted {
            java.util.Objects.requireNonNull(execution);
            if (!execution.died()) {
                throw new IllegalArgumentException("PlayerExecuted requires a successful execution death");
            }
        }
        public UUID player() { return execution.player(); }
        public net.methanium.veiled.game.history.role.RoleSnapshot executedRole() { return execution.executedRole(); }
    }

    record PlayerNominated(UUID nominator, UUID nominee, int round, long nominationId) implements GameEvent {}
    record PlayerAddedToExecutionBoard(UUID player, long nominationId) implements GameEvent {}
    record VoteLocked(UUID voter, UUID nominee, long nominationId, VoteIntent intent, boolean baseYes) implements GameEvent {}
    record VoteProgressed(UUID nominee, VoteProgress previous, VoteProgress current) implements GameEvent {}
    record MeetingEnded(int round, int executionAttempts) implements GameEvent {}
    record ExecutionBoardFinalized(int round, UUID councillor) implements GameEvent {}
    record PlayerRevived(UUID player) implements GameEvent {}
    record RoleChanged(UUID player, String previousRole, String newRole) implements GameEvent {}
    record NightStep(int round, ResolutionStep step) implements GameEvent {}
}
