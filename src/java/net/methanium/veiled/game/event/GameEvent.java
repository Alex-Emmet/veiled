package net.methanium.veiled.game.event;

import java.util.UUID;

import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.meeting.VoteIntent;
import net.methanium.veiled.game.meeting.VoteProgress;
import net.methanium.veiled.game.ability.ResolutionStep;

public sealed interface GameEvent {
    record GameStarted()
        implements GameEvent {}

    record MorningStarted(int round)
        implements GameEvent {}

    record EveningStarted(int round)
        implements GameEvent {}

    record PlayerDied(DeathRecord death) implements GameEvent {
        public UUID player() { return death.victim(); }
        public DeathCause cause() { return death.cause(); }
        public net.methanium.veiled.game.MatchPhase phase() { return death.phase(); }
        public java.util.List<net.methanium.veiled.game.death.DeathSource> sources() { return death.sources(); }
        public net.methanium.veiled.game.history.RoleSnapshot victimRole() { return death.victimRole(); }
        public int livingBeforeBatch() { return death.livingBeforeBatch(); }
        public int livingAfterBatch() { return death.livingAfterBatch(); }
        public boolean causedByInstigatorKill() { return death.causedByInstigatorKill(); }
    }

    record PlayerExecuted(
        UUID player
    ) implements GameEvent {}

    record PlayerNominated(UUID nominator, UUID nominee, int round, long nominationSequence) implements GameEvent {}
    record VoteLocked(UUID voter, UUID nominee, long nominationSequence, VoteIntent intent, boolean baseYes) implements GameEvent {}
    record VoteProgressed(UUID nominee, VoteProgress previous, VoteProgress current) implements GameEvent {}
    record MeetingEnded(int round, int executions) implements GameEvent {}
    record PlayerRevived(UUID player) implements GameEvent {}
    record RoleChanged(UUID player, String previousRole, String newRole) implements GameEvent {}
    record NightStep(int round, ResolutionStep step) implements GameEvent {}
}
