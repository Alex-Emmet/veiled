package net.methanium.veiled.game.participant;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.mechanics.status.StatusLifetime;

class DevouredParticipationTest {
    @Test
    void devouredPlayersKeepNominationAndEarlyEndAccess() {
        var fixture = devouredParticipant();
        var session = fixture.session();
        var devoured = fixture.player();
        var participation = session.participation();

        assertTrue(participation.devoured(devoured));
        assertTrue(participation.canNominate(devoured));
        assertTrue(participation.canCallEarlyEnd(devoured));
    }

    @Test
    void devouredPlayersDoNotContributeVotes() {
        var fixture = devouredParticipant();
        var session = fixture.session();
        var devoured = fixture.player();
        var participation = session.participation();

        assertFalse(participation.contributesVote(devoured));
        assertFalse(participation.countsTowardVoteThreshold(devoured));
    }

    @Test
    void deadDevouredPlayersKeepNoGhostVotes() {
        var fixture = devouredParticipant();
        var session = fixture.session();
        var devoured = fixture.player();
        devoured.markDead();
        var participation = session.participation();

        assertFalse(participation.contributesVote(devoured));
        assertFalse(participation.countsTowardVoteThreshold(devoured));
        assertFalse(participation.canSpendDeadYes(devoured));
        assertFalse(participation.canNominate(devoured));
    }
    private record Fixture(GameSession session, GamePlayer player) {}

    private static Fixture devouredParticipant() {
        var session = TestSessionFactory.createConfiguredRoles("monk", "soldier", "spy", "imp");
        var player = session.players().getFirst();
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            session.players().get(1).id(), player.id(), CoreStatuses.DEVOURED, 0, new StatusLifetime.SourceDeath()));
        return new Fixture(session, player);
    }

}
