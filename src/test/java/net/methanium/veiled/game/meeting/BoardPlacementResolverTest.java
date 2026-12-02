package net.methanium.veiled.game.meeting;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementEffect;
import net.methanium.veiled.game.mechanics.meeting.board.BoardPlacementResolver;
import net.methanium.veiled.game.mechanics.meeting.board.BoardQualificationBlock;
import net.methanium.veiled.game.mechanics.meeting.nomination.NominationSession;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;
import net.methanium.veiled.game.mechanics.meeting.VoteSession;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.game.content.role.definition.RoleDefinition;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleModifierBinding;
import net.methanium.veiled.game.content.role.definition.RoleScores;
import net.methanium.veiled.game.content.role.setup.RoleSetupHooks;
import net.methanium.veiled.game.content.role.roster.model.RosterModifiers;
import net.methanium.veiled.game.content.role.definition.Team;

class BoardPlacementResolverTest {
    @Test
    void agitatorFloorsScoreAtOneAboveRequiredThreshold() {
        GameSession session = TestSessionFactory.create(5);
        UUID nominee = session.players().getFirst().id();
        var nomination = new NominationSession(1, session.players().get(1).id(), nominee);
        nomination.addPlacementEffect(new BoardPlacementEffect(session.players().get(1).id(), "agitator",
            BoardPlacementEffect.ActivationKind.NOMINATION, true, 1));
        VoteSession vote = vote(nomination, 1);

        var placement = new BoardPlacementResolver().resolve(session, vote);

        assertTrue(placement.qualifies());
        assertTrue(placement.thresholdBypassed());
        assertEquals(4, placement.placementScore());
    }

    @Test
    void advocateBlockOverridesAgitatorThresholdBypass() {
        GameSession session = TestSessionFactory.create(5);
        var advocate = session.players().getFirst();
        UUID nominee = session.players().get(1).id();
        PlayerTestAccess.setRole(advocate, new RoleInstance(new RoleDefinition("test_advocate", "", "", Team.GOOD,
            RoleArchetype.VILLAGER, List.of(), RosterModifiers.NONE, List.of(),
            List.of(RoleModifierBinding.persistsAfterDeath("test_advocate_block", context -> Optional.of(
                new BoardQualificationBlock(advocate.id(), "test_advocate", "advocate_requires_base_yes",
                    UUID.randomUUID(), "test_advocate", "advocate_protection", 1)))), List.of(), List.of(), List.of(),
            RoleScores.UNSCORED, RoleSetupHooks.NONE, List.of(), List.of())));
        var nomination = new NominationSession(1, session.players().get(2).id(), nominee);
        nomination.addPlacementEffect(new BoardPlacementEffect(session.players().get(2).id(), "agitator",
            BoardPlacementEffect.ActivationKind.NOMINATION, true, 1));

        var placement = new BoardPlacementResolver().resolve(session, vote(nomination, 1));

        assertTrue(placement.thresholdBypassed());
        assertFalse(placement.qualifies());
        assertEquals(4, placement.placementScore());
    }

    private static VoteSession vote(NominationSession nomination, int yesCount) {
        VoteSession vote = new VoteSession(nomination, List.of());
        vote.setProgress(new VoteProgress(Map.of(), yesCount, 5, 3, yesCount >= 3));
        return vote;
    }
}
