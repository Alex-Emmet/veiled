package net.methanium.veiled.game.content.core;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.List;
import java.util.Optional;
import net.methanium.veiled.game.mechanics.death.model.DeathRequest;
import net.methanium.veiled.game.mechanics.death.model.SuccessionCause;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.mechanics.status.StatusFlag;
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

    private static final int SCARLET_REQUIRED_SURVIVORS = 5;

    public static int scarletMinimumStartingPlayers() {
        // One qualifying death is the smallest possible death batch.
        return SCARLET_REQUIRED_SURVIVORS + 1;
    }

    private static boolean enoughScarletSurvivors(int survivors) {
        return survivors >= SCARLET_REQUIRED_SURVIVORS;
    }

    private static List<GamePlayer> livingScarletWomen(GameSession session) {
        return session.playersBySeat().stream()
            .filter(GamePlayer::alive)
            .filter(player -> player.role() != null)
            .filter(player -> player.role().definition().id().equals("scarlet_woman"))
            .toList();
    }

    public static Optional<GamePlayer> scarletClaimantForBatch(
            GameSession session, DeathRecord death) {
        if (hasLivingInstigator(session)) return Optional.empty();
        var first = firstClaimableInstigatorDeathInBatch(session, death);
        if (first.isEmpty()
                || !enoughScarletSurvivors(first.get().livingAfterBatch())) {
            return Optional.empty();
        }
        return livingScarletWomen(session).stream().findFirst();
    }

    // Interception can forecast only the victim currently being considered.
    public static boolean potentialManCanRedirectTo(GameSession session, UUID targetId) {
        var target = session.player(targetId);
        if (!target.alive()) return false;

        int bestCaseSurvivors = (int) session.players().stream()
            .filter(GamePlayer::alive).count() - 1;
        boolean scarlet = potentialManScarletReservationPresent(
            session, bestCaseSurvivors);
        boolean impFallback = target.role().definition().id().equals("imp")
            && !potentialManImpCandidates(session).isEmpty();
        return scarlet || impFallback;
    }

    public static List<GamePlayer> potentialManImpFallbackCandidates(
            GameSession session, DeathRecord death, DeathRequest request) {
        if (death.victimRole() == null
                || !death.victimRole().roleId().equals("imp")
                || request.successionCause() != SuccessionCause.POTENTIAL_MAN_REDIRECTION
                || potentialManScarletReservationPresent(
                    session, death.livingAfterBatch())) {
            return List.of();
        }
        return potentialManImpCandidates(session);
    }

    private static boolean potentialManScarletReservationPresent(
            GameSession session, int survivors) {
        return enoughScarletSurvivors(survivors)
            && livingScarletWomen(session).stream().anyMatch(player ->
                !session.statuses().hasFlag(player, StatusFlag.DUD_ABILITIES));
    }

    private static List<GamePlayer> potentialManImpCandidates(GameSession session) {
        return session.playersBySeat().stream()
            .filter(GamePlayer::alive)
            .filter(player -> player.effectiveTeam() == Team.BAD)
            .filter(player ->
                player.role().definition().archetype() == RoleArchetype.ACCOMPLICE)
            .toList();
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
