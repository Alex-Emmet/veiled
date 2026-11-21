package net.methanium.veiled.game.fixtures;

import java.util.List;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.information.ObserverRegistrationSnapshot;
import net.methanium.veiled.game.history.information.RegistrationSnapshot;
import net.methanium.veiled.game.history.meeting.NominationRecord;
import net.methanium.veiled.game.history.meeting.VoteRecord;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteIntent;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.game.session.state.GameSession;

public final class MeetingLedgerFixture {
    private MeetingLedgerFixture() {}
    public static GameSession provocateurSession() {
        var session = TestSessionFactory.createConfiguredRoles("provocateur", "monk", "soldier", "butler", "poisoner", "imp");
        var owner = session.players().getFirst();
        ExpandedRoleTestSupport.assign(session, owner, session.content().role("provocateur"));
        return session;
    }
    public static void registeredMonkVote(GameSession session, GamePlayer nominee, GamePlayer voter) {
        long nominationId = 41;
        session.ledger().nomination(new NominationRecord(0, 0, nominee.id(), nominee.id(), nominationId));
        session.ledger().vote(new VoteRecord(0, nominationId, nominee.id(), voter.id(), VoteIntent.YES,
            true, false, true, true, null, null, List.of(new ObserverRegistrationSnapshot(nominee.id(),
                new RegistrationSnapshot("monk", Team.GOOD, RoleArchetype.VILLAGER)))));
    }
}
