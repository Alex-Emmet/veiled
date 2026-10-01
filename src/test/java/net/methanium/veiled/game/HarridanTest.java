package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.methanium.veiled.game.ability.AbilityAvailabilityContext;
import net.methanium.veiled.game.ability.AbilityInstance;
import net.methanium.veiled.game.ability.AbilityRegistry;
import net.methanium.veiled.game.core.CoreStatuses;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.meeting.EffectiveVoteState;
import net.methanium.veiled.game.meeting.VoteProgress;
import net.methanium.veiled.game.role.RoleInstance;
import net.methanium.veiled.game.role.RoleRegistry;

class HarridanTest {
    @BeforeEach
    void initializeContent() {
        AbilityRegistry.initialize();
        RoleRegistry.initialize();
    }

    @Test
    void curseChoiceIsAvailableEverySecondNight() {
        GameSession session = setup();
        var ability = session.players().getFirst().abilities().stream()
            .filter(value -> value.definition().id().equals("vote_curse")).findFirst().orElseThrow();
        var context = new AbilityAvailabilityContext(session, session.players().getFirst(), ability, null);

        assertFalse(ability.definition().availabilityRule().available(context));
        session.advanceRound();
        assertTrue(ability.definition().availabilityRule().available(context));
        session.advanceRound();
        assertFalse(ability.definition().availabilityRule().available(context));
    }

    @Test
    void effectiveYesOnQualifiedNominationKillsCursedPlayer() {
        GameSession session = setup();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            harridan.id(), target.id(), CoreStatuses.VOTE_CURSE, 1));
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.YES));

        assertFalse(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.VOTE_CURSE, harridan.id()).isEmpty());
    }

    @Test
    void visibleYesWithEffectiveNoDoesNotTriggerCurse() {
        GameSession session = setup();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            harridan.id(), target.id(), CoreStatuses.VOTE_CURSE, 1));
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.NO));

        assertTrue(target.alive());
        assertTrue(session.statuses().find(target, CoreStatuses.VOTE_CURSE, harridan.id()).isPresent());
    }

    @Test
    void curseStopsTriggeringAfterHarridanDies() {
        GameSession session = setup();
        var harridan = session.players().getFirst();
        var target = session.players().get(1);
        TestSessionFactory.applyStatus(session, new net.methanium.veiled.game.action.StatusApplication(
            harridan.id(), target.id(), CoreStatuses.VOTE_CURSE, 1));
        harridan.markDead();
        session.resolveEvent(voteProgress(target.id(), EffectiveVoteState.YES));

        assertTrue(target.alive());
    }

    private static GameSession setup() {
        GameSession session = TestSessionFactory.create(5);
        for (int index = 0; index < session.players().size(); index++) {
            var player = session.players().get(index);
            player.setRole(new RoleInstance(RoleRegistry.get(index == 0 ? "harridan" : "washerwoman")));
            if (index == 0) {
                player.abilities().add(new AbilityInstance(AbilityRegistry.get("vote_curse")));
                player.abilities().add(new AbilityInstance(AbilityRegistry.get("vote_curse_trigger")));
            }
        }
        return session;
    }

    private static GameEvent.VoteProgressed voteProgress(java.util.UUID target, EffectiveVoteState state) {
        VoteProgress qualified = new VoteProgress(Map.of(target, state), 4, 5, 3, true);
        return new GameEvent.VoteProgressed(target, VoteProgress.empty(), qualified);
    }
}
