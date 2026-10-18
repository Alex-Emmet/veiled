package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusLifetime;

class DevouredParticipationTest {
    @Test
    void devouredPlayersKeepNominationAndEarlyEndAccess() {
        GameSession session = TestSessionFactory.createConfiguredRoles("monk", "soldier", "spy", "imp");
        GamePlayer devoured = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            session.players().get(1).id(), devoured.id(), CoreStatuses.DEVOURED, 0,
            new StatusLifetime.SourceDeath()));
        var participation = session.participation();

        assertTrue(participation.devoured(devoured));
        assertTrue(participation.canNominate(devoured));
        assertTrue(participation.canCallEarlyEnd(devoured));
    }

    @Test
    void devouredPlayersDoNotContributeVotes() {
        GameSession session = TestSessionFactory.createConfiguredRoles("monk", "soldier", "spy", "imp");
        GamePlayer devoured = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            session.players().get(1).id(), devoured.id(), CoreStatuses.DEVOURED, 0,
            new StatusLifetime.SourceDeath()));
        var participation = session.participation();

        assertFalse(participation.contributesVote(devoured));
        assertFalse(participation.countsTowardVoteThreshold(devoured));
    }

    @Test
    void deadDevouredPlayersKeepNoGhostVotes() {
        GameSession session = TestSessionFactory.createConfiguredRoles("monk", "soldier", "spy", "imp");
        GamePlayer devoured = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            session.players().get(1).id(), devoured.id(), CoreStatuses.DEVOURED, 0,
            new StatusLifetime.SourceDeath()));
        devoured.markDead();
        var participation = session.participation();

        assertFalse(participation.contributesVote(devoured));
        assertFalse(participation.countsTowardVoteThreshold(devoured));
        assertFalse(participation.canSpendDeadYes(devoured));
        assertFalse(participation.canNominate(devoured));
    }
}
