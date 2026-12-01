package net.methanium.veiled.game.role.transition;

import net.methanium.veiled.game.participant.player.PlayerTestAccess;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.TestSessionFactory;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.mechanics.ability.availability.AbilityAvailabilityContext;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityInstance;
import net.methanium.veiled.game.mechanics.ability.definition.AbilityRegistry;
import net.methanium.veiled.game.content.core.CoreStatuses;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.meeting.voting.state.EffectiveVoteState;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteProgress;
import net.methanium.veiled.game.content.role.definition.RoleInstance;
import net.methanium.veiled.game.content.role.definition.RoleRegistry;

class HarridanTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void curseChoiceIsAvailableEveryNight() {
        GameSession session = setup();
        var ability = session.players().getFirst().abilities().stream()
            .filter(value -> value.definition().id().equals("vote_curse")).findFirst().orElseThrow();
        var context = new AbilityAvailabilityContext(session, session.players().getFirst(), ability, null);

        assertTrue(ability.definition().availabilityRule().available(context));
        SessionTestAccess.advanceRound(session);
        assertTrue(ability.definition().availabilityRule().available(context));
        SessionTestAccess.advanceRound(session);
        assertTrue(ability.definition().availabilityRule().available(context));
    }

    @Test
    void effectiveYesOnQualifiedNominationKillsCursedPlayer() {
        GameSession session = cursedTarget();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.YES));

        assertFalse(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.VOTE_CURSE, harridan.id()).isEmpty());
    }

    @Test
    void visibleYesWithEffectiveNoDoesNotTriggerCurse() {
        GameSession session = cursedTarget();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.NO));

        assertTrue(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.VOTE_CURSE, harridan.id()).isPresent());
    }

    @Test
    void curseStopsTriggeringAfterHarridanDies() {
        GameSession session = cursedTarget();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        harridan.markDead();
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.YES));

        assertTrue(target.alive());
    }

    private static GameSession cursedTarget() {
        var session = setup();
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.mechanics.action.effect.status.StatusApplication(
            session.players().getFirst().id(), session.players().get(1).id(), CoreStatuses.VOTE_CURSE, 1));
        return session;
    }

    private static GameSession setup() {
        GameSession session = TestSessionFactory.create(5);
        for (int index = 0; index < session.players().size(); index++) {
            var player = session.players().get(index);
            PlayerTestAccess.setRole(player, new RoleInstance(RoleRegistry.get(index == 0 ? "harridan" : "washerwoman")));
            if (index == 0) {
                PlayerTestAccess.addAbility(player, new AbilityInstance(AbilityRegistry.get("vote_curse")));
                PlayerTestAccess.addAbility(player, new AbilityInstance(AbilityRegistry.get("vote_curse_trigger")));
            }
        }
        return session;
    }

    private static GameEvent.VoteProgressed voteProgress(java.util.UUID target, EffectiveVoteState state) {
        VoteProgress qualified = new VoteProgress(Map.of(target, state), 4, 5, 3, true);
        return new GameEvent.VoteProgressed(target, VoteProgress.empty(), qualified);
    }
}
