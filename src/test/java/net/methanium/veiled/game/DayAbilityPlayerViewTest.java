package net.methanium.veiled.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.methanium.veiled.network.PlayerViewService;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.map.PositionKind;

final class DayAbilityPlayerViewTest {
    @Test
    void finalizedInitialNightDoesNotLockFirstDayAbilities() {
        var session = ExpandedRoleTestSupport.session("slayer", "juggler", "monk", "imp");
        session.beginInitialNightForTesting(0);
        session.forceCloseNightSelection();
        long tick = 0;
        while (session.phase() == MatchPhase.NIGHT_RESOLUTION && tick < 100) {
            session.tick(++tick);
        }
        assertEquals(MatchPhase.MORNING, session.phase());
        session.tick(++tick);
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
}
