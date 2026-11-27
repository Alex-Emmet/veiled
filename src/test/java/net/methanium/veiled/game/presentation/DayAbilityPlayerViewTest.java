package net.methanium.veiled.game.presentation;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.state.SessionTestAccess;
import net.methanium.veiled.game.fixtures.ExpandedRoleTestSupport;

import net.methanium.veiled.server.runtime.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.map.model.position.PositionKind;

final class DayAbilityPlayerViewTest {
    @Test
    void finalizedInitialNightDoesNotLockFirstDayAbilities() {
        var session = ExpandedRoleTestSupport.session("slayer", "juggler", "monk", "imp");
        SessionTestAccess.beginInitialNight(session, 0);
        session.forceCloseNightSelection();
        long tick = 0;
        while (session.phase() == MatchPhase.NIGHT_RESOLUTION && tick < 100) {
            session.tick(++tick);
        }
        assertEquals(MatchPhase.MORNING, session.phase());
        SessionTestAccess.finishMorning(session);
        assertEquals(MatchPhase.FREE_DAY, session.phase());
        assertEquals(1, session.round());
        // The test map has no day spawn, so give projected positions a valid region.
        for (var player : session.players()) {
            session.positionController().assign(player.id(),
                PositionAssignments.free(PositionKind.FREE, session.slot(player).meetingSeat()));
        }

        var views = new PlayerViewService();
        for (String abilityId : new String[] { "slayer_shot", "juggler_guesses" }) {
            var player = session.players().stream()
                .filter(value -> value.abilities().stream()
                    .anyMatch(ability -> ability.definition().id().equals(abilityId)))
                .findFirst().orElseThrow();
            assertTrue(session.actions().nightSelectionLocked(player.id()));
            var ability = views.build(session, player.id()).abilities().stream()
                .filter(value -> value.id().equals(abilityId)).findFirst().orElseThrow();
            assertTrue(ability.availableNow(), abilityId);
            assertFalse(ability.selectionLocked(), abilityId);
        }

        var imp = session.players().get(3);
        var kill = views.build(session, imp.id()).abilities().stream()
            .filter(value -> value.id().equals("imp_kill")).findFirst().orElseThrow();
        assertTrue(kill.selectionLocked());
        assertFalse(kill.availableNow());
    }

    @Test
    void onlyOpenDayAbilityIsAvailableDuringMeetingDiscussion() {
        var session = ExpandedRoleTestSupport.session("slayer", "juggler", "chef", "imp");
        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();

        var views = new PlayerViewService();
        var slayer = session.players().get(0);
        var slayerView = views.build(session, slayer.id()).abilities().stream()
            .filter(value -> value.id().equals("slayer_shot")).findFirst().orElseThrow();
        assertTrue(slayerView.availableNow());

        var juggler = session.players().get(1);
        var jugglerView = views.build(session, juggler.id()).abilities().stream()
            .filter(value -> value.id().equals("juggler_guesses")).findFirst().orElseThrow();
        assertFalse(jugglerView.availableNow());
    }

    @Test
    void nominationImmediatelyClosesSlayerOpenDayWindow() {
        var session = slayerMeeting();

        var slayer = session.players().get(0);
        var shot = ExpandedRoleTestSupport.ability(slayer, "slayer_shot");
        var views = new PlayerViewService();
        assertTrue(views.build(session, slayer.id()).abilities().stream()
            .filter(value -> value.id().equals("slayer_shot")).findFirst().orElseThrow().availableNow());

        session.nominate(session.players().get(1).id(), session.players().get(2).id());

        assertEquals(MeetingState.RETURNING_TO_SEATS, session.meeting().state());
        assertFalse(views.build(session, slayer.id()).abilities().stream()
            .filter(value -> value.id().equals("slayer_shot")).findFirst().orElseThrow().availableNow());
        var rejection = assertThrows(GameRuleException.class, () -> session.selectAbility(
            slayer.id(), shot.instanceId(), new AbilityTarget.PlayerTarget(session.players().get(1).id())));
        assertEquals("NOT_OPEN_DAY", rejection.getMessage());
        assertEquals(1, shot.usesRemaining());
    }

    @Test
    void closedOpenDayWindowIsRejectedBeforeTargetValidation() {
        var session = slayerMeeting();

        var slayer = session.players().get(0);
        var shot = ExpandedRoleTestSupport.ability(slayer, "slayer_shot");
        session.nominate(session.players().get(1).id(), session.players().get(2).id());

        assertEquals(MeetingState.RETURNING_TO_SEATS, session.meeting().state());

        var rejection = assertThrows(GameRuleException.class, () -> session.selectAbility(
            slayer.id(), shot.instanceId(), new AbilityTarget.PlayerTarget(slayer.id())));

        assertEquals("NOT_OPEN_DAY", rejection.getMessage());
        assertEquals(1, shot.usesRemaining());
    }
    private static net.methanium.veiled.game.session.state.GameSession slayerMeeting() {
        var session = ExpandedRoleTestSupport.session("slayer", "chef", "chef", "imp");
        SessionTestAccess.beginMeeting(session, 100);
        session.beginMeetingDiscussion();
        return session;
    }
}
