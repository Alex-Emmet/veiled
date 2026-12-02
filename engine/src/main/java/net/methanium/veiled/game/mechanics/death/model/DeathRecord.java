package net.methanium.veiled.game.mechanics.death.model;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathCause;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.role.RoleSnapshot;

public record DeathRecord(UUID victim, DeathCause cause, int round, MatchPhase phase,
        List<DeathSource> sources, RoleSnapshot victimRole, long batchId,
        int livingBeforeBatch, int livingAfterBatch, DeathEventId eventId, MatchPhase logicalPhase) implements net.methanium.veiled.game.history.HistoryFact {
    public DeathRecord(UUID victim, DeathCause cause, int round, MatchPhase phase, List<DeathSource> sources,
            RoleSnapshot victimRole, long batchId, int livingBeforeBatch, int livingAfterBatch, DeathEventId eventId) {
        this(victim, cause, round, phase, sources, victimRole, batchId, livingBeforeBatch, livingAfterBatch, eventId, phase);
    }
    public DeathRecord(UUID victim, DeathCause cause, int round, MatchPhase phase, List<DeathSource> sources) {
        this(victim, cause, round, phase, sources, null, -1L, -1, -1, null);
    }

    public DeathRecord(UUID victim, DeathCause cause, int round, MatchPhase phase, List<DeathSource> sources,
            RoleSnapshot victimRole, int livingBeforeBatch, int livingAfterBatch) {
        this(victim, cause, round, phase, sources, victimRole, -1L, livingBeforeBatch, livingAfterBatch, null);
    }

    public DeathRecord(UUID victim, DeathCause cause, int round, MatchPhase phase, List<DeathSource> sources,
            RoleSnapshot victimRole, long batchId, int livingBeforeBatch, int livingAfterBatch) {
        this(victim, cause, round, phase, sources, victimRole, batchId, livingBeforeBatch, livingAfterBatch, null);
    }

    public DeathRecord { sources = List.copyOf(sources); }

    public boolean causedByInstigatorKill() {
        return sources.stream().anyMatch(source -> source.attackKind() == AttackKind.DEMON_NIGHT_KILL);
    }

    public boolean causedByGoodAbility() {
        return sources.stream().anyMatch(source -> source.actorTeam() == Team.GOOD);
    }
}
