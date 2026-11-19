package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.Optional;
import java.util.UUID;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;

public final class InstigatorSuccessionRules {
    private InstigatorSuccessionRules() {}

    public static boolean hasLivingInstigator(GameSession session) {
        return session.players().stream().anyMatch(player -> player.alive() && player.role() != null
            && player.role().definition().archetype() == RoleArchetype.INSTIGATOR);
    }

    static boolean isSelfSuccessionDeath(DeathRecord death) {
        return death.sources().stream().anyMatch(source ->
            source.actor().equals(death.victim())
                && ("imp_kill".equals(source.abilityId())
                    || "greater_imp_kill".equals(source.abilityId())));
    }

    static boolean hasDedicatedExecutionSuccession(DeathRecord death) {
        return death.cause() == net.methanium.veiled.game.mechanics.death.model.DeathCause.EXECUTION
            && death.victimRole() != null && death.victimRole().roleId().equals("hydra");
    }

    public static boolean isFirstSelfSuccessionDeathInBatch(GameSession session, DeathRecord death) {
        Optional<DeathRecord> first = session.ledger().deaths().stream()
            .filter(record -> record.batchId() == death.batchId())
            .filter(InstigatorSuccessionRules::isSelfSuccessionDeath)
            .findFirst();
        return first.map(record -> record.victim().equals(death.victim())).orElse(true);
    }

    public static Optional<DeathRecord> firstInstigatorDeathInBatch(GameSession session, DeathRecord death) {
        return session.ledger().deaths().stream()
            .filter(record -> record.batchId() == death.batchId())
            .filter(record -> record.victimRole() != null)
            .filter(record -> record.victimRole().archetype() == RoleArchetype.INSTIGATOR)
            .findFirst();
    }

    public static Optional<DeathRecord> firstClaimableInstigatorDeathInBatch(GameSession session, DeathRecord death) {
        return session.ledger().deaths().stream()
            .filter(record -> record.batchId() == death.batchId())
            .filter(record -> record.victimRole() != null)
            .filter(record -> record.victimRole().archetype() == RoleArchetype.INSTIGATOR)
            .filter(record -> !isSelfSuccessionDeath(record))
            .filter(record -> !hasDedicatedExecutionSuccession(record))
            .findFirst();
    }

    public static Optional<GamePlayer> scarletClaimantForBatch(GameSession session, DeathRecord death) {
        if (hasLivingInstigator(session)) return Optional.empty();
        Optional<DeathRecord> first = firstClaimableInstigatorDeathInBatch(session, death);
        if (first.isEmpty() || first.get().livingBeforeBatch() < 5) return Optional.empty();
        return session.playersBySeat().stream()
            .filter(GamePlayer::alive)
            .filter(player -> player.role() != null)
            .filter(player -> player.role().definition().id().equals("scarlet_woman"))
            .findFirst();
    }

    public static boolean scarletClaimsThisDeath(GameSession session, UUID scarletWoman, DeathRecord death) {
        Optional<DeathRecord> first = firstClaimableInstigatorDeathInBatch(session, death);
        return first.isPresent() && first.get().victim().equals(death.victim())
            && scarletClaimantForBatch(session, death).map(GamePlayer::id).filter(scarletWoman::equals).isPresent();
    }

    public static boolean scarletClaimsThisDeath(GameSession session, DeathRecord death) {
        Optional<DeathRecord> first = firstClaimableInstigatorDeathInBatch(session, death);
        return first.isPresent() && first.get().victim().equals(death.victim())
            && scarletClaimantForBatch(session, death).isPresent();
    }

    public static boolean reservedForScarletClaim(GameSession session, UUID playerId, DeathRecord death) {
        return scarletClaimantForBatch(session, death).map(GamePlayer::id).filter(playerId::equals).isPresent();
    }
}
