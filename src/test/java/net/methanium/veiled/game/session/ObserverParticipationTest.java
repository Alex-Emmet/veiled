package net.methanium.veiled.game.session;

import net.methanium.veiled.game.fixtures.TestSessionFactory;

import java.util.UUID;
import net.methanium.veiled.server.audience.ObserverAccessPolicy;
import net.methanium.veiled.server.audience.MatchAudienceService;
import net.methanium.veiled.server.audience.ObserverEntry;
import net.methanium.veiled.server.audience.ObserverMode;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ObserverParticipationTest {
    @Test void admissionRejectsParticipantsEvenWhenTheyAreAdministrators() {
        var session = TestSessionFactory.createConfiguredRoles("soldier", "chef", "monk", "imp");
        UUID outsider = UUID.randomUUID();
        assertThrows(RuntimeException.class, () -> ObserverAccessPolicy.validate(null, outsider, ObserverMode.NORMAL, false));
        assertThrows(RuntimeException.class, () -> ObserverAccessPolicy.validate(session, session.players().getFirst().id(), ObserverMode.NORMAL, true));
        assertThrows(RuntimeException.class, () -> ObserverAccessPolicy.validate(session, session.players().getFirst().id(), ObserverMode.ADMIN, true));
        assertThrows(RuntimeException.class, () -> ObserverAccessPolicy.validate(session, outsider, ObserverMode.ADMIN, false));
        assertDoesNotThrow(() -> ObserverAccessPolicy.validate(session, outsider, ObserverMode.NORMAL, false));
        assertDoesNotThrow(() -> ObserverAccessPolicy.validate(session, outsider, ObserverMode.ADMIN, true));
    }

    @Test void audienceNeverChangesRolesParticipantsOrGhostRevival() {
        var session = TestSessionFactory.createConfiguredRoles("soldier", "chef", "monk", "imp");
        var audience = new MatchAudienceService();
        var players = java.util.List.copyOf(session.players());
        var roles = players.stream().map(player -> player.role()).toList();
        var vote = new net.methanium.veiled.game.mechanics.meeting.VoteSession(players.getFirst().id(), players.stream().map(player -> player.id()).toList());
        var resolver = new net.methanium.veiled.game.mechanics.meeting.VoteResolver();
        var threshold = resolver.resolveProgress(session, vote);
        UUID observer = UUID.randomUUID(), admin = UUID.randomUUID();
        audience.register(new ObserverEntry(observer, session.matchId(), ObserverMode.NORMAL, java.util.UUID.randomUUID()));
        audience.register(new ObserverEntry(admin, session.matchId(), ObserverMode.ADMIN, java.util.UUID.randomUUID()));
        assertEquals(players, session.players());
        assertEquals(roles, session.players().stream().map(player -> player.role()).toList());
        assertEquals(threshold.requiredCount(), resolver.resolveProgress(session, vote).requiredCount());
        assertEquals(threshold.livingCount(), resolver.resolveProgress(session, vote).livingCount());
        assertNull(session.findPlayer(observer));
        assertNull(session.findPlayer(admin));
        assertThrows(RuntimeException.class, () -> session.requireParticipant(observer));
        assertThrows(RuntimeException.class, () -> session.requireParticipant(admin));
        var ghost = players.getFirst();
        ghost.markDead();
        assertFalse(session.participation().canNominate(ghost));
        assertTrue(session.participation().canSpendDeadYes(ghost));
        int votes = ghost.voting().deadYesVotesRemaining();
        assertTrue(votes > 0);
        ghost.voting().consumeDeadYes();
        assertEquals(votes - 1, ghost.voting().deadYesVotesRemaining());
        assertFalse(audience.observing(ghost.id()));
        session.life().revive(ghost.id());
        assertTrue(ghost.alive());
        assertSame(roles.getFirst(), ghost.role());
    }
}
